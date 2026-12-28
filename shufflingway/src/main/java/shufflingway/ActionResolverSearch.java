package shufflingway;

import static shufflingway.ActionResolverPatterns.*;

import static shufflingway.ActionResolver.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Search parsers split out of {@link ActionResolver}.
 *
 * <p>Bodies only: {@code ActionResolver} keeps every dispatch chain and calls these
 * through a wildcard static import, so call order -- which is load-bearing, because
 * matchers use {@code find()} -- is unchanged.
 */
final class ActionResolverSearch {

	private ActionResolverSearch() {}

    static Consumer<GameContext> tryParseRfpAllFwdExceptElementsThenTwiceDeck(String text) {
        Matcher m = RFP_ALL_FWD_EXCEPT_ELEMENTS_THEN_TWICE_DECK.matcher(text);
        if (!m.find()) return null;
        String elem1 = m.group("elem1");
        String elem2 = m.group("elem2");
        return ctx -> {
            ctx.logEntry("Effect: Remove from game all Forwards other than " + elem1 + " and " + elem2);
            List<ForwardTarget> toRemove = new ArrayList<>();
            for (int i = 0; i < ctx.p1ForwardCount(); i++) {
                CardData fwd = ctx.p1Forward(i);
                if (!ctx.fieldCardHasElement(fwd, elem1) && !ctx.fieldCardHasElement(fwd, elem2))
                    toRemove.add(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
            }
            for (int i = 0; i < ctx.p2ForwardCount(); i++) {
                CardData fwd = ctx.p2Forward(i);
                if (!ctx.fieldCardHasElement(fwd, elem1) && !ctx.fieldCardHasElement(fwd, elem2))
                    toRemove.add(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
            }
            for (boolean side : new boolean[] { true, false })
                for (GameContext.ActingForward af : ctx.actingForwards(side))
                    if (!ctx.fieldCardHasElement(af.card(), elem1) && !ctx.fieldCardHasElement(af.card(), elem2))
                        toRemove.add(af.slot());
            eachAtOnce(ctx, toRemove, ctx::removeTargetFromGame);
            int deckRfp = toRemove.size() * 2;
            if (deckRfp > 0) {
                ctx.logEntry("Effect: Remove top " + deckRfp + " card(s) of deck from game (2 × " + toRemove.size() + " removed)");
                ctx.removeTopCardsOfDeckFromGame(deckRfp, null);   // nothing refers back to these
            }
        };
    }
    /** Parses "You may reveal 1 [Element] card from your hand." */
    static Consumer<GameContext> tryParseMayRevealElementFromHand(String text) {
        Matcher m = YOU_MAY_REVEAL_ELEMENT_FROM_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        String element = m.group("element");
        return ctx -> {
            ctx.logEntry("Effect: May reveal 1 " + element + " card from hand");
            ctx.mayRevealCardByElementFromHand(element);
        };
    }
    /** Parses "Your opponent randomly places N card(s) from their hand at the bottom of their deck." */
    static Consumer<GameContext> tryParseOpponentRandomHandToBottomDeck(String text) {
        Matcher m = OPPONENT_RANDOM_HAND_TO_BOTTOM_DECK.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group(1));
        return ctx -> {
            ctx.logEntry("Effect: Opponent randomly places " + count + " hand card(s) at bottom of their deck");
            ctx.forceOpponentRandomHandToBottomOfDeck(count);
        };
    }
    /**
     * Parses "Your opponent reveals their hand. Select N card(s) in their hand.
     * Your opponent removes it from the game."
     */
    /**
     * "Your opponent reveals their hand. Select N card(s) in their hand. Your opponent removes it
     * from the game. You can cast it as though you owned it this turn." — 14-127H Zidane. Must
     * precede {@link #tryParseRevealSelectHandRfp}, which shares the prefix and dropped the cast.
     * The removed cards are found by diffing the opponent's removed zone around the removal.
     */
    static Consumer<GameContext> tryParseRevealSelectHandRfpCastableThisTurn(String text) {
        Matcher m = REVEAL_SELECT_HAND_RFP_CASTABLE_THIS_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Opponent reveals hand — select " + count
                    + " to remove from game; castable as though you owned it this turn");
            List<CardData> before = ctx.opponentRemovedFromGame();
            ctx.selectFromOpponentHandAndRfp(count);
            for (CardData c : ctx.opponentRemovedFromGame()) {
                boolean isNew = true;
                for (CardData b : before) if (b == c) { isNew = false; break; }
                if (isNew) ctx.makeRemovedCardCastable(c, false, true);
            }
        };
    }

    static Consumer<GameContext> tryParseRevealSelectHandRfp(String text) {
        Matcher m = REVEAL_SELECT_HAND_RFP.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group(1));
        return ctx -> {
            ctx.logEntry("Effect: Opponent reveals hand — select " + count + " to remove from game");
            ctx.selectFromOpponentHandAndRfp(count);
        };
    }
    /**
     * Parses "Your opponent reveals their hand. Select up to N card(s) in their hand.
     * Your opponent removes them from the game. At the end of your opponent's turn, add them
     * to their owner's hand." (29-054R Great Malboro).
     *
     * <p>Must precede {@link #tryParseRevealSelectHandRfp}: the two share a prefix and that one
     * would claim the text, dropping the delayed return and making the removal permanent.
     */
    static Consumer<GameContext> tryParseRevealSelectHandRfpUntilEndOfOppTurn(String text) {
        Matcher m = REVEAL_SELECT_HAND_RFP_UNTIL_END_OF_OPP_TURN.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Opponent reveals hand — select up to " + count
                    + " to remove from game until the end of their turn");
            ctx.selectFromOpponentHandRfpUntilEndOfOpponentTurn(count);
        };
    }
    /**
     * Parses "Your opponent reveals their hand. Select N [restriction] card(s) from their hand.
     * Your opponent discards this card." — the discard sibling of
     * {@link #tryParseRevealSelectHandRfp}.
     */
    static Consumer<GameContext> tryParseRevealSelectHandDiscard(String text) {
        Matcher m = REVEAL_SELECT_HAND_DISCARD.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        String cardType = m.group("cardtype");
        String costStr  = m.group("cost");
        String excluded = m.group("excl");

        Predicate<CardData> eligible = null;
        String desc = "card";
        if (cardType != null) {
            String type = cardType.replaceFirst("(?i)s$", "");
            // "Character" is not a card type of its own — it is the Forward/Backup/Monster union.
            eligible = type.equalsIgnoreCase("Character")
                    ? c -> !"Summon".equalsIgnoreCase(c.type())
                    : c -> type.equalsIgnoreCase(c.type());
            desc = type;
        } else if (costStr != null) {
            int minCost = Integer.parseInt(costStr);
            eligible = c -> c.cost() >= minCost;
            desc = "card of cost " + minCost + " or more";
        } else if (excluded != null) {
            eligible = c -> !excluded.equalsIgnoreCase(c.type());
            desc = "card other than a " + excluded;
        }
        final Predicate<CardData> filter = eligible;
        final String filterDesc = desc;
        return ctx -> {
            ctx.logEntry("Effect: Opponent reveals hand — select " + count + " " + filterDesc
                    + " to discard");
            ctx.selectFromOpponentHandAndDiscard(count, filter, filterDesc);
        };
    }
    /**
     * Parses the one-sentence phrasing of {@link #tryParseRevealSelectHandDiscard} — "your opponent
     * reveals their hand, and you select 1 card for your opponent to discard from their hand"
     * (16-022R Erwin, 23-020C Red Mage). No restriction group: both printings expose the whole hand
     * and let the ability user pick anything from it, which is what a null filter means here.
     */
    static Consumer<GameContext> tryParseRevealHandAndSelectDiscard(String text) {
        Matcher m = REVEAL_HAND_AND_SELECT_DISCARD.matcher(text.trim());
        if (!m.matches()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Opponent reveals hand — select " + count + " card(s) to discard");
            ctx.selectFromOpponentHandAndDiscard(count, null, "card");
        };
    }

    /** Parses "Opponent reveals hand. You may select 1 → opponent discards it and draws 1." */
    static Consumer<GameContext> tryParseRevealHandOptPickDiscardOppDraw(String text) {
        if (!REVEAL_HAND_OPT_PICK_DISCARD_OPP_DRAW.matcher(text).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Opponent reveals hand — optionally select 1 to discard, opponent draws 1");
            ctx.revealHandOptPickDiscardOpponentDraws();
        };
    }
    /** Parses "Opponent reveals hand. You may select 1 [other than a X] → remove from game, opponent draws 1." */
    static Consumer<GameContext> tryParseRevealHandOptPickRfpOppDraw(String text) {
        Matcher m = REVEAL_HAND_OPT_PICK_RFP_OPP_DRAW.matcher(text);
        if (!m.find()) return null;
        String excluded = m.group("excl");
        Predicate<CardData> eligible = excluded == null ? null : c -> !excluded.equalsIgnoreCase(c.type());
        String desc = excluded == null ? "card" : "card other than a " + excluded;
        return ctx -> {
            ctx.logEntry("Effect: Opponent reveals hand — optionally select 1 " + desc
                    + " to RFP, opponent draws 1");
            ctx.revealHandOptPickRfpOpponentDraws(eligible, desc);
        };
    }
    static Consumer<GameContext> tryParsePutSourceToBottomOfDeck(String text, CardData source) {
        if (source == null) return null;
        Matcher m = PUT_SOURCE_TO_BOTTOM_OF_DECK.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry("Effect: " + source.name() + " → bottom of its owner's deck");
            ctx.putSourceToBottomOfDeck(source);
        };
    }
    /**
     * The deck-top twin of {@link #tryParsePutSourceToBottomOfDeck} — "Put [Self] on top of its
     * owner's deck." (Fiona 16-118C). Kept adjacent so the pair stays visible as one decision.
     */
    static Consumer<GameContext> tryParsePutSourceOnTopOfDeck(String text, CardData source) {
        if (source == null) return null;
        Matcher m = PUT_SOURCE_ON_TOP_OF_DECK.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry("Effect: " + source.name() + " → top of its owner's deck");
            ctx.putSourceOnTopOfDeck(source);
        };
    }
    /**
     * "Put [Self] on top of its owner's deck and shuffle your deck. Draw 1 card." — 19-089H Gau.
     * {@code null} when what follows cannot be read, so no half of it runs alone.
     */
    static Consumer<GameContext> tryParsePutSourceOnTopOfDeckAndShuffle(String text, CardData source) {
        if (source == null) return null;
        Matcher m = PUT_SOURCE_ON_TOP_OF_DECK_AND_SHUFFLE.matcher(text.trim());
        if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        String rest = m.group("rest");
        Consumer<GameContext> then = rest == null ? null : ActionResolver.parse(rest.trim(), source);
        if (rest != null && then == null) return null;
        return ctx -> {
            ctx.putSourceOnTopOfDeck(source);
            ctx.shuffleDeck();
            if (then != null) then.accept(ctx);
        };
    }
    static Consumer<GameContext> tryParseShuffleThenRevealPlayNamedRestBottom(String text, CardData source) {
        Matcher m = SHUFFLE_THEN_REVEAL_PLAY_NAMED_REST_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        int n           = Integer.parseInt(m.group("n"));
        String cardName = m.group("cardname").trim();
        if (source != null && !cardName.equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.shuffleDeck();
            ctx.revealTopNPlayNamedOntoFieldRestBottom(n, cardName);
        };
    }
    /**
     * Parses "Search for 1 [Type] of the same cost as the total cost of discarded cards to cast
     * [Self] and add it to your hand." — 16-107R Ezel.
     *
     * <p>The cost filter is not in the text: it is what the cards discarded from hand for CP to pay
     * for this card added up to, which only the payment record knows and only at resolution. So the
     * number is read off the context inside the effect rather than baked in at parse time, and an
     * exact match is used — "the same cost" is not a ceiling.
     *
     * <p>A cast paid without discarding leaves a total of 0, and no Forward in the corpus costs 0.
     * The search is skipped with a log rather than run against an empty pool, which would open a
     * picker over nothing; the two are the same outcome and only one of them says why.
     *
     * <p>Declines when the sentence names a card other than the printing, since the payment record
     * is per-card and another name is asking about a cast this one did not make.
     */
    static Consumer<GameContext> tryParseSearchCostOfCardsDiscardedToCast(String text, CardData source) {
        Matcher m = SEARCH_COST_OF_CARDS_DISCARDED_TO_CAST.matcher(text.trim());
        if (!m.matches()) return null;
        if (source == null || source.name() == null
                || !m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        String type = m.group("type").toLowerCase(Locale.ROOT);
        boolean anyType = type.equals("card");
        final boolean fwd = anyType || type.equals("forward") || type.equals("character");
        final boolean bkp = anyType || type.equals("backup")  || type.equals("character");
        final boolean mon = anyType || type.equals("monster") || type.equals("character");
        final boolean smn = anyType || type.equals("summon");
        return ctx -> {
            int total = ctx.totalCostOfCardsDiscardedToCast(source);
            if (total <= 0) {
                ctx.logEntry("Effect: no cards were discarded to cast " + source.name()
                        + " — nothing of cost 0 to search for");
                return;
            }
            ctx.logEntry("Effect: Search for 1 " + type + " of cost " + total
                    + " (the total cost of the cards discarded to cast " + source.name() + ")");
            ctx.searchDeckForCard(fwd, bkp, mon, smn, total, null, null, null, null, null, null,
                    null, "hand", 1, false, null);
        };
    }
    static Consumer<GameContext> tryParseRevealPlayNamedWithMaxCostRestBottom(String text) {
        Matcher m = REVEAL_PLAY_NAMED_MAX_COST_REST_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        int n           = Integer.parseInt(m.group("n"));
        String cardName = m.group("cardname").trim();
        int maxCost     = Integer.parseInt(m.group("maxcost"));
        return ctx -> ctx.revealTopNPlayNamedWithMaxCostOntoFieldRestBottom(n, cardName, maxCost);
    }
    /**
     * Parses "Reveal the top N cards of your deck. Play as many Job [J] [Type]s as you want with a
     * total cost of [C] or less among them onto the field and return the other cards to the bottom
     * of your deck in any order." — Warrior of Light 10-065L — and Curilla 22-097L's "Play up to 2
     * Job Knight with a total cost of 4 or less", which caps the count as well as the budget.
     *
     * <p>Curilla names no type noun. Playing onto the field is what settles what she meant: a
     * Summon cannot be played there, so the missing noun reads as "Character" rather than as no
     * type filter at all.
     */
    static Consumer<GameContext> tryParseRevealPlayJobTypeTotalCostRestBottom(String text) {
        Matcher m = REVEAL_PLAY_JOB_TYPE_TOTAL_COST_REST_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        int    n         = Integer.parseInt(m.group("n"));
        String job       = m.group("job").trim();
        String type      = m.group("type") != null ? cap(m.group("type").trim()) : "Character";
        int    maxPlay   = m.group("max") != null ? Integer.parseInt(m.group("max")) : Integer.MAX_VALUE;
        int    totalCost = Integer.parseInt(m.group("totalcost"));
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — play "
                    + (maxPlay == Integer.MAX_VALUE ? "any number of" : "up to " + maxPlay)
                    + " Job " + job + " " + type + "s totalling cost " + totalCost + " or less");
            ctx.revealTopNPlayUpToJobTypeWithTotalCostOntoFieldRestBottom(n, maxPlay, job, type, totalCost);
        };
    }
    /**
     * Parses "Reveal the top N cards of your deck. Play up to 1 [Type], up to 1 [Type] and up to 1
     * [Type] with a total cost of C or less among them onto the field and [rest]." —
     * Mid Previa 26-115H.
     *
     * <p>Must be tried ahead of {@link #tryParseRevealPlayJobTypeTotalCostRestBottom}, whose
     * pattern reads a single filter: this text names three, and one filter over all of them would
     * let three Forwards be played where the card allows one.
     *
     * <p>The quota list is expanded to one entry per card allowed, which is the form the dialog and
     * the AI both count against — "up to 2 Forwards" would arrive as two Forward entries.
     */
    static Consumer<GameContext> tryParseRevealPlayPerTypeQuotaTotalCost(String text) {
        Matcher m = REVEAL_PLAY_PER_TYPE_QUOTA_TOTAL_COST.matcher(text.trim());
        if (!m.matches()) return null;
        int n         = Integer.parseInt(m.group("n"));
        int totalCost = Integer.parseInt(m.group("totalcost"));
        List<String> types = new ArrayList<>();
        Matcher q = REVEAL_UP_TO_PER_TYPE_QUOTA.matcher(m.group("quotas"));
        while (q.find()) {
            int count = Integer.parseInt(q.group("count"));
            for (int i = 0; i < count; i++) types.add(cap(q.group("type")));
        }
        if (types.size() < 2) return null;
        RevealRest rest = m.group("bz") != null ? RevealRest.BREAK_ZONE : RevealRest.BOTTOM;
        String logDesc = "Reveal top " + n + " — play up to 1 " + String.join(", up to 1 ", types)
                + " totalling cost " + totalCost + " or less; rest to "
                + (rest == RevealRest.BREAK_ZONE ? "Break Zone" : "bottom");
        return ctx -> {
            ctx.logEntry("Effect: " + logDesc);
            ctx.revealTopNPlayPerTypeQuotaWithTotalCostOntoField(n, types, totalCost, rest);
        };
    }

    /**
     * Parses "Reveal the top N cards of your deck. Play up to 1 [quota] and up to 1 [quota] among
     * them onto the field. Then, shuffle the other cards and return them to the bottom of your
     * deck." — Jayden Rundall 30-104H. Each quota names a type, and may name a Category and a cost
     * ceiling; see {@link ActionResolverPatterns#REVEAL_PLAY_PER_QUOTA_REST_SHUFFLED_BOTTOM}.
     */
    static Consumer<GameContext> tryParseRevealPlayPerQuotaRestShuffledBottom(String text) {
        Matcher m = REVEAL_PLAY_PER_QUOTA_REST_SHUFFLED_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group("n"));
        List<RevealQuota> quotas = new ArrayList<>();
        Matcher q = REVEAL_PLAY_ONE_QUOTA.matcher(m.group("quotas"));
        while (q.find())
            quotas.add(new RevealQuota(Integer.parseInt(q.group("count")), null, cap(q.group("type")),
                    q.group("cat"), q.group("cost") != null ? Integer.parseInt(q.group("cost")) : -1));
        if (quotas.size() < 2) return null;
        String desc = RevealQuota.describeAll(quotas);
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — play " + desc + "; rest shuffled to bottom");
            ctx.revealTopNPlayPerQuotaOntoField(n, quotas, RevealRest.SHUFFLED_BOTTOM);
        };
    }

    static Consumer<GameContext> tryParseRevealPlayNamedOrJobMaxCostRestBottom(String text) {
        Matcher m = REVEAL_PLAY_NAMED_OR_JOB_MAX_COST_REST_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        int n           = Integer.parseInt(m.group("n"));
        int max         = Integer.parseInt(m.group("max"));
        String cardName = m.group("cardname").trim();
        String job      = m.group("job").trim();
        int maxCost     = Integer.parseInt(m.group("maxcost"));
        return ctx -> ctx.revealTopNPlayUpToNamedOrJobWithMaxCostOntoFieldRestBottom(n, max, cardName, job, maxCost);
    }
    /**
     * Parses "Search for up to 1 [half] and up to 1 [half] and play them onto the field" —
     * 11-124H Relm (two costs) and 19-109H Cherukiki (two card names).
     *
     * <p>Runs as two searches of the one deck, in printed order. Each is its own prompt, which is
     * also what makes "up to" work without a count: declining a search dialog takes nothing, and
     * the second search still happens.
     */
    static Consumer<GameContext> tryParseDualSearchPlayOntoField(String text) {
        Matcher m = DUAL_SEARCH_PLAY_ONTO_FIELD.matcher(text.trim());
        if (!m.matches()) return null;
        SearchHalf first  = SearchHalf.of(m.group("name1"), m.group("type1"), m.group("cost1"));
        SearchHalf second = SearchHalf.of(m.group("name2"), m.group("type2"), m.group("cost2"));
        return ctx -> {
            ctx.logEntry("Effect: Search deck for up to 1 " + first.label()
                    + " and up to 1 " + second.label() + " → field");
            first.search(ctx);
            second.search(ctx);
        };
    }

    /**
     * Parses "Search for up to 1 [half] and up to 1 [half] and add them to your hand" — 12-126R
     * Gawain. Two searches of the one deck in printed order, as {@link
     * #tryParseDualSearchPlayOntoField} runs them; {@code null} unless both halves read.
     */
    static Consumer<GameContext> tryParseDualSearchAddToHand(String text, CardData source, int xValue) {
        Matcher m = DUAL_SEARCH_ADD_TO_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> first  = tryParseSearchDeck("Search for " + m.group("first")  + " and add it to your hand.", source, xValue);
        Consumer<GameContext> second = tryParseSearchDeck("Search for " + m.group("second") + " and add it to your hand.", source, xValue);
        return first == null || second == null ? null : first.andThen(second);
    }

    /**
     * Parses 24-092R Gau's "Search for up to 1 Card Name Gau of cost X and up to 1 Monster of cost
     * X, play that Card Name Gau onto the field and add that Monster to your hand." Two searches of
     * the one deck in printed order, as {@link #tryParseDualSearchPlayOntoField} runs them, the
     * named card to the field and the typed one to the hand. "of cost X" is the 《X》 paid.
     * {@code null} unless the closing clause names back the two halves the search printed.
     */
    static Consumer<GameContext> tryParseDualSearchNameToFieldTypeToHand(String text, int xValue) {
        Matcher m = DUAL_SEARCH_NAME_TO_FIELD_TYPE_TO_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        String type = m.group("type").toLowerCase(Locale.ROOT);
        if (!name.equalsIgnoreCase(m.group("name2").trim()) || !type.equalsIgnoreCase(m.group("type2"))) return null;
        int nameCost = "X".equalsIgnoreCase(m.group("cost1")) ? xValue : Integer.parseInt(m.group("cost1"));
        int typeCost = "X".equalsIgnoreCase(m.group("cost2")) ? xValue : Integer.parseInt(m.group("cost2"));
        boolean chars = type.equals("character");
        return ctx -> {
            ctx.logEntry("Effect: Search deck for up to 1 Card Name " + name + " of cost " + nameCost
                    + " → field, and up to 1 " + type + " of cost " + typeCost + " → hand");
            // A name search spans every card type, as SearchHalf reads a bare name.
            ctx.searchDeckForCard(true, true, true, true, nameCost, null, name,
                    null, null, null, null, null, "field", 1, false, null);
            ctx.searchDeckForCard(chars || type.equals("forward"), chars || type.equals("backup"),
                    chars || type.equals("monster"), false, typeCost, null, null,
                    null, null, null, null, null, "hand", 1, false, null);
        };
    }

    /**
     * One half of {@link #tryParseDualSearchPlayOntoField} — a card name, or a type with an exact
     * cost. Exactly one of {@code cardName} and {@code type} is set, which is what the two
     * alternatives in the pattern guarantee.
     */
    private record SearchHalf(String cardName, String type, int cost) {

        static SearchHalf of(String cardName, String typeRaw, String costRaw) {
            if (cardName != null) return new SearchHalf(cardName.trim(), null, -1);
            String t = typeRaw.toLowerCase(java.util.Locale.ROOT).replaceAll("s$", "");
            return new SearchHalf(null, t, Integer.parseInt(costRaw));
        }

        String label() {
            return cardName != null ? "Card Name " + cardName : type + " of cost " + cost;
        }

        /** A name search spans every card type, the way the single-pool parser reads a bare name. */
        void search(GameContext ctx) {
            boolean anyChar = cardName != null || "character".equals(type);
            ctx.searchDeckForCard(anyChar || "forward".equals(type), anyChar || "backup".equals(type),
                    anyChar || "monster".equals(type), cardName != null || "summon".equals(type),
                    cost, null, cardName, null, null, null, null, null, "field", 1, false, null);
        }
    }

    static Consumer<GameContext> tryParseFlipUntilTypeToHandRestShuffleBottom(String text) {
        if (!FLIP_UNTIL_TYPE_TO_HAND_REST_SHUFFLE_BOTTOM.matcher(text.trim()).matches()) return null;
        return GameContext::flipUntilTypeToHandRestShuffleBottom;
    }
    /**
     * Parses "Turn over one card at a time from the top of your deck until [a | N] [Type][s] [of
     * cost C or less] [other than Card Name X] (is|are) revealed. Play (it|them) onto the field.
     * Then, shuffle the other cards [revealed] and return them to the bottom of your deck."
     *
     * <p>The play-onto-field arm of the flip-until family — 7-106L Agrias and 20-001R Ardyn.
     * Its two siblings above put the card into hand; only the destination differs, which is why
     * the whole sentence has to be read rather than composed from parts.
     *
     * <p>Ardyn reaches this as the "If you do so" tail of an optional Break Zone price, so it is
     * dispatched from {@code AutoAbilityTriggers} as well as from {@code parse()}.
     */
    static Consumer<GameContext> tryParseFlipUntilCharactersPlayOntoFieldRestShuffleBottom(String text) {
        Matcher m = FLIP_UNTIL_CHARACTERS_PLAY_ONTO_FIELD_REST_SHUFFLE_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        int    count   = m.group("count")   != null ? Integer.parseInt(m.group("count")) : 1;
        String type    = cap(m.group("type"));
        int    maxCost = m.group("maxcost") != null ? Integer.parseInt(m.group("maxcost")) : -1;
        String exclude = m.group("exclude") != null ? m.group("exclude").trim() : null;
        String label   = "Turn cards over until " + count + " " + type
                + (count == 1 ? "" : "s")
                + (maxCost >= 0 ? " of cost " + maxCost + " or less" : "")
                + (exclude != null ? " other than Card Name " + exclude : "")
                + " revealed — play onto field, rest shuffled to bottom";
        return ctx -> {
            ctx.logEntry("Effect: " + label);
            ctx.flipUntilCharactersPlayOntoFieldRestShuffleBottom(count, type, maxCost, exclude);
        };
    }

    /**
     * Parses "Turn over one card at a time from the top of your deck until a [Element] or [Element]
     * card is revealed. Add it to your hand. Then, shuffle the other cards and return them to the
     * bottom of your deck." — 13-042C White Mage, 13-005C Black Mage and their ten siblings.
     */
    static Consumer<GameContext> tryParseFlipUntilElementToHandRestShuffleBottom(String text) {
        Matcher m = FLIP_UNTIL_ELEMENT_TO_HAND_REST_SHUFFLE_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        String elem1 = m.group("elem1");
        String elem2 = m.group("elem2");
        return ctx -> {
            ctx.logEntry("Effect: Reveal from top of deck until a " + elem1 + " or " + elem2
                    + " card → hand; rest shuffled to bottom");
            ctx.flipUntilElementToHandRestShuffleBottom(elem1, elem2);
        };
    }
    static Consumer<GameContext> tryParseRevealPlayTypeOntoFieldRestBottom(String text) {
        String s = stripRestrictionSentences(text);
        Matcher m = REVEAL_PLAY_TYPE_ONTO_FIELD_REST_BOTTOM.matcher((s.isEmpty() ? text : s).trim());
        if (!m.matches()) return null;
        int n      = Integer.parseInt(m.group("n"));
        int max    = Integer.parseInt(m.group("max"));
        String typeRaw  = m.group("type");
        String category = m.group("category");
        String job      = m.group("job") != null ? m.group("job").trim() : null;
        // Every filter in the pattern is optional so that a Job can stand in for the card type
        // (7-049H Kelger's "Play 1 Job Dawn Warrior among them"). Declining when all three are
        // absent is what stops a bare "Play 1 among them" from reading as "play anything".
        if (typeRaw == null && category == null && job == null) return null;
        // "Character" is the widest pool the reveal picker has, so it is what a sentence naming a
        // Job and no type means: Kelger takes the Dawn Warrior whatever card type it is printed as.
        String normType = typeRaw == null ? "Character"
                : Character.toUpperCase(typeRaw.charAt(0)) + typeRaw.substring(1).toLowerCase();
        // No printed "up to" means the play is owed — 14-093H Luso against B-016 Ultimecia,
        // the same sentence with and without it.
        boolean mustPlay = m.group("upto") == null;
        // "up to 1 Job Chocobo or Card Name Chocobo" (30-041R Fat Chocobo): the Job slot takes both.
        String[] jobOrName = job == null ? new String[0] : job.split("(?i)\\s+or\\s+Card\\s+Name\\s+");
        if (jobOrName.length > 1) {
            if (jobOrName.length > 2 || typeRaw != null || category != null || mustPlay) return null;
            return ctx -> ctx.revealTopNPlayUpToNamedOrJobWithMaxCostOntoFieldRestBottom(n, max,
                    jobOrName[1].trim(), jobOrName[0].trim(), -1);
        }
        return ctx -> ctx.revealTopNPlayUpToTypeOntoFieldRestBottom(n, max, normType, category, job, mustPlay);
    }
    static Consumer<GameContext> tryParseRevealElementCardFromHandIfSoDraw(String text) {
        Matcher m = REVEAL_ELEMENT_CARD_FROM_HAND_IF_SO_DRAW.matcher(text.trim());
        if (!m.matches()) return null;
        String elementRaw = m.group("element");
        String element    = Character.toUpperCase(elementRaw.charAt(0)) + elementRaw.substring(1).toLowerCase();
        int drawCount     = Integer.parseInt(m.group("draw"));
        return ctx -> ctx.revealElementCardFromHandDraw(element, drawCount);
    }
    static Consumer<GameContext> tryParseRevealPlayElementTypeCostOntoFieldRestBottom(String text) {
        return tryParseRevealPlayElementTypeCostOntoFieldRestBottom(text, 0);
    }
    static Consumer<GameContext> tryParseRevealPlayElementTypeCostOntoFieldRestBottom(String text, int xValue) {
        // Strip "You can only cast [CardName] during your Main Phase." restriction prefix.
        String stripped = text.trim().replaceFirst(
                "(?i)You\\s+can\\s+only\\s+cast\\s+[^.]+?during\\s+your\\s+Main\\s+Phase[.!]?\\s*", "").trim();
        Matcher m = REVEAL_PLAY_ELEMENT_TYPE_COST_ONTO_FIELD_REST_BOTTOM.matcher(stripped);
        if (!m.matches()) return null;
        int n           = Integer.parseInt(m.group("n"));
        boolean anyNumber = m.group("anynum") != null;
        int max         = anyNumber ? Integer.MAX_VALUE : Integer.parseInt(m.group("max"));
        String typeRaw  = m.group("type");
        String normType = Character.toUpperCase(typeRaw.charAt(0)) + typeRaw.substring(1).toLowerCase();
        // The second alternative repeats the type ("Wind Character or Earth Character"), so a text
        // that changes it is saying something this parser cannot express — which type the single
        // cost ceiling applies to. Declined rather than guessed; no printing does it today.
        String type2Raw = m.group("type2");
        if (type2Raw != null && !type2Raw.equalsIgnoreCase(typeRaw)) return null;
        // In printed order: the list is rendered back to the player as the picker's label.
        List<String> elements = new ArrayList<>();
        for (String raw : new String[] { m.group("element"), m.group("element2") })
            if (raw != null) elements.add(Character.toUpperCase(raw.charAt(0)) + raw.substring(1).toLowerCase());
        String costStr  = m.group("cost");
        // Only the "any number of" form may omit the cost (23-070H Hythlodaeus). A counted play
        // with no cost is its type-only sibling's, RevealPlayTypeOntoFieldRestBottom (B-016
        // Ultimecia), which this reading would otherwise take from it.
        if (costStr == null && !anyNumber) return null;
        // No cost clause is no cost filter: -1, as elsewhere.
        int costVal     = costStr == null ? -1
                        : "X".equalsIgnoreCase(costStr) ? xValue : Integer.parseInt(costStr);
        // "of cost 4" and "of cost 4 or less" are different filters, and the printed "or less" is
        // the only thing separating them — 16-070L Kirin and 21-121L Warrior of Light name a cost
        // exactly. Reading the absent "or less" as a ceiling would let either play a cheaper card
        // than the printing allows, which is the wrong direction to be wrong in.
        String costCmp  = m.group("costless") != null ? "less" : null;
        RevealRest rest = m.group("resthand")    != null ? RevealRest.HAND
                        : m.group("restbz")      != null ? RevealRest.BREAK_ZONE
                        : m.group("restshuffle") != null ? RevealRest.SHUFFLED_BOTTOM
                        : RevealRest.BOTTOM;
        // As above: 16-070L Kirin says "Play 1", 21-121L Warrior of Light says "up to 2".
        // "Any number of" owes nothing.
        boolean mustPlay = !anyNumber && m.group("upto") == null;
        return ctx -> ctx.revealTopNPlayUpToElementTypeCostOntoField(n, max, elements, normType, costVal, costCmp, mustPlay, rest);
    }
    /**
     * Parses Syldra 29-101H's "Reveal the top N cards of your deck. Play 1 [Type] of cost C or less
     * other than Multi-Element or 1 Card Name X of cost D or less among them onto the field and
     * return the other cards to the bottom of your deck in any order."
     *
     * <p>One card is played, from whichever of the two alternatives it satisfies. Each alternative
     * brings its own cost ceiling, so the Faris branch reaches cards the Forward branch cannot.
     */
    static Consumer<GameContext> tryParseRevealPlayTypeCostOrNamedCostRestBottom(String text) {
        Matcher m = REVEAL_PLAY_TYPE_COST_OR_NAMED_COST_REST_BOTTOM
                .matcher(stripCastTimingPrefix(text));
        if (!m.matches()) return null;
        int n           = Integer.parseInt(m.group("n"));
        String typeRaw  = m.group("type");
        String normType = Character.toUpperCase(typeRaw.charAt(0)) + typeRaw.substring(1).toLowerCase();
        int typeMaxCost = Integer.parseInt(m.group("typecost"));
        boolean exclMulti = m.group("except") != null;
        String cardName = m.group("cardname").trim();
        int nameMaxCost = Integer.parseInt(m.group("namecost"));
        return ctx -> ctx.revealTopNPlayTypeCostOrNamedCostOntoFieldRestBottom(
                n, normType, typeMaxCost, exclMulti, cardName, nameMaxCost);
    }
    /**
     * Parses Banon's "Reveal the top card of your deck. If it is a [Type], cancel all effects
     * choosing [Name]." — reveals the top deck card and cancels the in-progress selection when it
     * is of the given type.
     */
    static Consumer<GameContext> tryParseCancelChosenRevealTopIfType(String text) {
        Matcher m = CANCEL_CHOSEN_REVEAL_TOP_IF_TYPE.matcher(text.trim());
        if (!m.find()) return null;
        String type = m.group("type");
        return ctx -> {
            ctx.logEntry("Effect: reveal top of deck; if a " + type + ", cancel the effect choosing your Character");
            ctx.revealTopDeckCancelChosenIfType(type);
        };
    }
    static Consumer<GameContext> tryParseRandomRevealHandCastIfSummonFree(String text) {
        if (!RANDOM_REVEAL_HAND_CAST_IF_SUMMON_FREE.matcher(text.trim()).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Randomly reveal 1 card from hand — cast it for free if it is a Summon");
            ctx.randomRevealHandCastIfSummonFree();
        };
    }
    /**
     * 11-136S Cloud's "a Forward that costs 1 CP more than the Forward put into the Break Zone" and
     * 4-094R Magic Pot's "a Forward with the same name as the Forward you put into the Break Zone",
     * each played onto the field. The Forward is the one paid as this ability's cost; the source
     * is excluded so Magic Pot, put into the Break Zone alongside it, can never be taken for it.
     */
    static Consumer<GameContext> tryParseSearchForwardKeyedToBzCostForward(String text, CardData source) {
        Matcher m = SEARCH_FORWARD_KEYED_TO_BZ_COST_FORWARD.matcher(text.trim());
        if (!m.matches()) return null;
        final int more = m.group("more") != null ? Integer.parseInt(m.group("more")) : -1;
        return ctx -> {
            CardData paid = ctx.bzCostForwards().stream()
                    .filter(c -> c != source).findFirst().orElse(null);
            if (paid == null) {
                ctx.logEntry("No Forward was put into the Break Zone for this ability — effect fizzles");
                ctx.markEffectFizzled();
                return;
            }
            if (more >= 0) {
                int cost = paid.cost() + more;
                ctx.logEntry("Effect: Search for 1 Forward of cost " + cost + " (" + paid.name()
                        + " + " + more + ") and play it onto the field");
                ctx.searchDeckForCard(true, false, false, false, cost, null, null, null,
                        null, null, null, null, "field", 1, false, null);
            } else {
                ctx.logEntry("Effect: Search for 1 Forward named " + paid.name()
                        + " and play it onto the field");
                ctx.searchDeckForCard(true, false, false, false, -1, null, paid.name(), null,
                        null, null, null, null, "field", 1, false, null);
            }
        };
    }
    static Consumer<GameContext> tryParseSearchAndCastSummonFree(String text, CardData source) {
        Matcher m = SEARCH_AND_CAST_SUMMON_FREE_PATTERN.matcher(text.trim());
        if (!m.find()) return null;
        String element = m.group("element");
        String costStr = m.group("cost");
        int maxCost = costStr != null ? Integer.parseInt(costStr) : -1;
        // "If you cast a Summon of cost N or more with this ability, put [Self] into the Break
        // Zone." — 2-142R Lenne. Only honoured when the name is this card's own: read off any other
        // name it would break a card the sentence is not about, so the rider is dropped instead.
        String selfBreakName = m.group("selfname");
        final int selfBreakCost = m.group("selfbreakcost") != null
                && source != null && selfBreakName != null
                && selfBreakName.trim().equalsIgnoreCase(source.name())
                ? Integer.parseInt(m.group("selfbreakcost")) : -1;
        return ctx -> {
            ctx.logEntry("Effect: Search deck for " + (element != null ? element + " " : "") + "Summon"
                    + (maxCost >= 0 ? " (cost " + maxCost + " or less)" : "") + ", cast for free or Break Zone"
                    + (selfBreakCost >= 0 ? " — " + source.name() + " breaks if it cost " + selfBreakCost + " or more" : ""));
            int castCost = ctx.searchAndCastSummonFreeFromDeck(maxCost, element);
            if (selfBreakCost >= 0 && castCost >= selfBreakCost) {
                ctx.logEntry("Effect: cast a Summon of cost " + castCost + " — put " + source.name()
                        + " into the Break Zone");
                ctx.putSourceIntoBreakZone(source);
            }
        };
    }
    /**
     * Parses 23-124L Eiko's "You may search for 1 Summon and remove it from the game. You can cast
     * it without paying the cost this turn."
     *
     * <p>Sibling of {@link #tryParseSearchAndCastSummonFree} and the reason both exist: that one
     * casts the Summon there and then, this one hands the player a permission they may spend at any
     * point in the turn. Only the destination clause tells them apart, so both are anchored.
     *
     * <p>The "you may" is asked before the search rather than being read off a declined pick.
     * Searching a deck is a public event other abilities react to, so a player who declines has to
     * be seen not to have searched — the same reason {@link GameContext#promptYouMay} exists.
     */
    static Consumer<GameContext> tryParseSearchSummonRfgFreeCastThisTurn(String text) {
        Matcher m = SEARCH_SUMMON_RFG_FREE_CAST_THIS_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        final boolean optional = m.group("may") != null;
        final String  element  = m.group("element");
        final String  costStr  = m.group("cost");
        final int     maxCost  = costStr != null ? Integer.parseInt(costStr) : -1;
        final String  label    = (element != null ? element + " " : "") + "Summon"
                + (maxCost >= 0 ? " of cost " + maxCost + " or less" : "");
        return ctx -> {
            if (optional && !ctx.promptYouMay("Search for 1 " + label
                    + " and remove it from the game?")) {
                ctx.logEntry("Effect: declined to search");
                return;
            }
            ctx.logEntry("Effect: Search deck for 1 " + label
                    + ", remove it from the game — castable free this turn");
            ctx.searchSummonRfgFreeCastThisTurn(maxCost, element);
        };
    }
    /**
     * Parses 22-110L Citra's payoff, "search for 1 Summon of cost 3 or less and remove it from the
     * game. Then, cast it without paying the cost."
     *
     * <p>The instruction form of {@link #tryParseSearchSummonRfgFreeCastThisTurn}: same search,
     * same removal, but the cast happens now instead of being on offer for the turn. Anchored for
     * the reason that one is — the two texts differ only in their last clause.
     */
    static Consumer<GameContext> tryParseSearchSummonRfgThenCastFree(String text) {
        Matcher m = SEARCH_SUMMON_RFG_THEN_CAST_FREE.matcher(text.trim());
        if (!m.matches()) return null;
        final String element = m.group("element");
        final String costStr = m.group("cost");
        final int    maxCost = costStr != null ? Integer.parseInt(costStr) : -1;
        final String label   = (element != null ? element + " " : "") + "Summon"
                + (maxCost >= 0 ? " of cost " + maxCost + " or less" : "");
        return ctx -> {
            ctx.logEntry("Effect: Search deck for 1 " + label
                    + ", remove it from the game, then cast it for free");
            ctx.searchSummonRfgThenCastFree(maxCost, element);
        };
    }
    /**
     * Parses "Your opponent reveals N cards from their hand. Select 1 card among them.
     * Your opponent discards this card." (14-035C Don Corneo)
     *
     * <p>Two players decide here — the opponent picks what to reveal, the ability user picks
     * what dies — which is why this does not reuse
     * {@link GameContext#selectFromOpponentHandAndDiscard}: that one exposes the whole hand.
     */
    static Consumer<GameContext> tryParseOpponentRevealNSelectOneDiscard(String text) {
        Matcher m = OPPONENT_REVEAL_N_SELECT_ONE_DISCARD_PATTERN.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Opponent reveals " + count
                    + " cards from hand — select 1 for them to discard");
            ctx.opponentRevealsSelectOneDiscard(count);
        };
    }
    /**
     * 17-137S Rydia: "you may search for N Summons each with a different cost. Then, your opponent
     * selects 1 card among them and puts it into the Break Zone. Add the other to your hand."
     *
     * <p>One parser for all three sentences, because they are one effect and each is unreadable
     * without the others. Before this the last sentence was claimed on its own by
     * {@code tryParseReturnNamedToHand}, which read "the other" as a card name and searched the
     * field for it — the search, the opponent's selection and the Break Zone put went with it.
     */
    static Consumer<GameContext> tryParseSearchSummonsDiffCostOpponentSelects(String text) {
        Matcher m = SEARCH_SUMMONS_DIFF_COST_OPPONENT_SELECTS_ONE.matcher(text.trim());
        if (!m.matches()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Search for " + count + " Summons of different costs — "
                    + "opponent selects 1 for the Break Zone, the other goes to hand");
            ctx.searchSummonsDiffCostOpponentSelectsOneBreakRestToHand(count);
        };
    }

    /**
     * Parses "Your opponent shows/reveals his/her hand", and chains whatever follows it.
     *
     * <p>The chaining is not decoration. This matcher runs with {@code find()}, so without it the
     * reveal claims the whole ability off its first sentence: 16-109C Kyrie's "Then, look at the
     * top 2 cards of your deck. Return these to the top and/or bottom of your deck in any order."
     * was discarded entirely, and independent-sentence composition could not rescue it because
     * that pair is linked by "these" and composition is all-or-nothing.
     *
     * <p>A remainder that does not parse is left undone rather than guessed at, which is the
     * behaviour this already had for the whole tail.
     */
    static Consumer<GameContext> tryParseOpponentRevealHand(String text, CardData source, int xValue) {
        Matcher m = OPPONENT_REVEAL_HAND_PATTERN.matcher(text);
        if (!m.find()) return null;
        String rest = text.substring(m.end()).trim()
                .replaceFirst("^[.!]\\s*", "")
                .replaceFirst("(?i)^Then\\b[,\\s]+", "");
        Consumer<GameContext> after = rest.isEmpty() ? null : parse(rest, source, xValue);
        return ctx -> {
            ctx.logEntry("Effect: Opponent reveals hand");
            ctx.revealOpponentHand();
            if (after != null) after.accept(ctx);
        };
    }
    /**
     * Parses one or more "If it is/has [cond], [action]" clauses following a
     * "Reveal the top card of your deck" header.
     * Each action is either a card-referencing op code or a standalone effect
     * parsed by {@link #parse}.
     */
    static Consumer<GameContext> tryParseChooseFwdRevealCostParity(String text) {
        Matcher m = CHOOSE_FWD_REVEAL_COST_PARITY_PATTERN.matcher(text.trim());
        if (!m.matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 Forward, reveal top card — even cost→bounce, odd cost→4000 damage + dull + freeze");
            List<ForwardTarget> ts = selectTargets(ctx, 1, false, false, false, null, null, null, false, false,
                    -1, null, -1, null, true, false, false, null, null, null, null, false, null, false);
            if (ts.isEmpty()) return;
            ForwardTarget t = ts.get(0);
            ctx.revealTopDeckCostParityEffect(
                ctx2 -> {
                    ctx2.logEntry("Even cost — returning chosen Forward to owner's hand");
                    returnTargetsToOwnersHand(ctx2, List.of(t));
                },
                ctx2 -> {
                    ctx2.logEntry("Odd cost — dealing 4000 damage, dulling and freezing chosen Forward");
                    ctx2.damageTarget(t, 4000);
                    ctx2.dullAndFreezeTarget(t);
                },
                // Mog (VI) prints "Add the revealed card to your hand" after each branch, and the
                // pattern above requires both copies of that sentence to match.
                true
            );
        };
    }
    /**
     * 11-035R Setzer's Slots — "Reveal the top card of your deck. If the revealed card's CP cost
     * is an odd number, [A]. If the revealed card's CP cost is an even number, [B]."
     *
     * <p>Separate from {@link #tryParseRevealTopDeck} because the condition is a parity test on
     * the revealed card rather than the "If it is/has …" its clause pattern reads, and separate
     * from {@link #tryParseChooseFwdRevealCostParity} because that one is anchored on a chosen
     * Forward and on the "Add the revealed card to your hand" trailer this printing lacks — which
     * is why {@code false} is passed for the disposition.
     *
     * <p><b>Both halves must parse before either is claimed.</b> This ability is the reason the
     * whole family was looked at: {@code tryParseAllFieldEffect} used to reach into the odd branch
     * with {@code find()}, lift "break all the dull Forwards opponent controls" out from behind
     * its condition and run it unconditionally — and, reading neither the state nor the side,
     * break every Character on the table. Claiming one branch here would put that back.
     */
    static Consumer<GameContext> tryParseRevealCostParityEffects(String text, CardData source) {
        Matcher m = REVEAL_COST_PARITY_EFFECTS.matcher(text.trim());
        if (!m.matches()) return null;
        // "odd … even" or "even … odd"; a printing repeating one parity twice is a misread.
        if (m.group("first").equalsIgnoreCase(m.group("second"))) return null;

        Consumer<GameContext> firstFn  = parse(m.group("firsteffect").trim(),  source);
        Consumer<GameContext> secondFn = parse(m.group("secondeffect").trim(), source);
        if (firstFn == null || secondFn == null) return null;

        boolean firstIsOdd = m.group("first").equalsIgnoreCase("odd");
        Consumer<GameContext> onOdd  = firstIsOdd ? firstFn  : secondFn;
        Consumer<GameContext> onEven = firstIsOdd ? secondFn : firstFn;

        return ctx -> {
            ctx.logEntry("Effect: Reveal top card — odd and even CP cost each do something");
            ctx.revealTopDeckCostParityEffect(onEven, onOdd, false);
        };
    }
    /**
     * {@link #tryParseRevealTopDeck} for the cost-tiered form only — "When the revealed card's cost
     * is 2 or less, … When … is 6 or more, …" (10-072L Shantotto). Read ahead of the Choose chain,
     * which found the first tier's "choose 1 Summon in your Break Zone" and ran it with no reveal.
     * Narrowed to that wording so the rest of the reveal family keeps its place in the chain.
     */
    static Consumer<GameContext> tryParseRevealTopDeckCostTiers(String text, CardData source) {
        if (!REVEALED_CARD_COST_CLAUSE.matcher(text).find()) return null;
        return tryParseRevealTopDeck(text, source);
    }

    static Consumer<GameContext> tryParseRevealTopDeck(String text, CardData source) {
        Matcher header = REVEAL_TOP_DECK_HEADER.matcher(text);
        if (!header.find()) return null;
        boolean opponentDeck = header.group("who").toLowerCase(java.util.Locale.ROOT).contains("opponent");
        List<RevealClause> clauses = new ArrayList<>();
        Matcher m = REVEAL_CLAUSE_PATTERN.matcher(text);
        while (m.find()) {
            Predicate<CardData> cond;
            if (m.group("otherwise") != null) {
                if (clauses.isEmpty()) return null;
                cond = clauses.get(clauses.size() - 1).condition().negate();
            } else {
                cond = parseRevealCondition((m.group("costkw") != null ? "cost " : "") + m.group("cond").trim());
            }
            RevealClause clause = buildRevealClause(cond, m.group("action").trim(), source);
            if (clause == null) return null;
            // "When the revealed card's cost is …" is a delayed auto ability, on the Stack by itself.
            if (m.group("costkw") != null && clause.effect() != null)
                clause = new RevealClause(clause.condition(), null,
                        afterPaying(true, source, m.group("action").trim(), 0, clause.effect()));
            clauses.add(clause);
        }
        if (clauses.isEmpty()) return null;
        String whose = opponentDeck ? "opponent's" : "your";
        return ctx -> {
            ctx.logEntry("Effect: Reveal top card of " + whose + " deck (" + clauses.size() + " clause(s))");
            ctx.revealTopDeckCard(clauses, opponentDeck);
        };
    }
    static Consumer<GameContext> tryParseEachPlayerRevealCharacterMayPlay(String text) {
        Matcher m = EACH_PLAYER_REVEAL_CHARACTER_MAY_PLAY.matcher(text);
        if (!m.find()) return null;
        String typeStr = m.group("type").trim();
        java.util.function.Predicate<CardData> eligible = card -> meetsTypeCheck(card, typeStr);
        return ctx -> {
            ctx.logEntry("Effect: Each player reveals top card, may play if " + typeStr);
            ctx.revealEachPlayerTopDeckMayPlay(eligible);
        };
    }
    static Consumer<GameContext> tryParseNameJobOrCategoryRevealAddToHand(String text) {
        Matcher m = NAME_JOB_OR_CATEGORY_REVEAL_ADD_TO_HAND.matcher(text);
        if (!m.find()) return null;
        int reveal = Integer.parseInt(m.group("reveal"));
        int maxAdd = Integer.parseInt(m.group("maxAdd"));
        return ctx -> {
            ctx.logEntry("Effect: Name 1 Job or Category — reveal top " + reveal + ", add up to " + maxAdd + " matching Characters to hand");
            String[] choice = ctx.selectJobOrCategory("Name 1 Job or Category:");
            if (choice == null || choice[1] == null || choice[1].isBlank()) return;
            ctx.logEntry("Named " + choice[0] + ": " + choice[1]);
            String jobFilter = "job".equalsIgnoreCase(choice[0]) ? choice[1] : null;
            String catFilter = "category".equalsIgnoreCase(choice[0]) ? choice[1] : null;
            ctx.revealTopAddUpToMatchingRestBottom(reveal, maxAdd, jobFilter, catFilter, null, "Character");
        };
    }
    static Consumer<GameContext> tryParseRevealTopNCategoryToHand(String text) {
        String s = stripRestrictionSentences(text);
        Matcher m = REVEAL_TOP_N_CATEGORY_TO_HAND.matcher(s.isEmpty() ? text : s);
        if (!m.find()) return null;
        int n = Integer.parseInt(m.group("n"));
        int max = Integer.parseInt(m.group("max"));
        String cat = m.group("cat");
        String type = m.group("type");
        // "Add up to 2 Category X cards" is an offer; "Add 1 Category VI Character" is not.
        boolean mustAdd = m.group("upto") == null;
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — add " + (mustAdd ? "" : "up to ") + max
                    + " Category " + cat + (type != null ? " " + type : "") + " to hand, rest to bottom");
            ctx.revealTopAddUpToMatchingRestBottom(n, max, null, cat, null, type, -1, null, null, mustAdd);
        };
    }
    /**
     * Parses "reveal the top N cards … Add 1 Job X [or Card Name Y] … bottom of your deck."
     * Splits the captured filter terms into a job filter and a card-name filter (each
     * bar-separated when multiple terms of the same kind appear) and forwards them to
     * {@link GameContext#revealTopAddUpToMatchingRestBottom}.
     */
    static Consumer<GameContext> tryParseRevealTopNJobOrNameToHand(String text) {
        String s = stripRestrictionSentences(text);
        Matcher m = REVEAL_TOP_N_JOB_OR_NAME_TO_HAND.matcher(s.isEmpty() ? text : s);
        if (!m.find()) return null;
        int n = Integer.parseInt(m.group("n"));
        StringBuilder jobs  = new StringBuilder();
        StringBuilder names = new StringBuilder();
        appendFilterTerm(jobs, names, m.group("first"));
        appendFilterTerm(jobs, names, m.group("second"));
        String jobFilter      = jobs.length()  > 0 ? jobs.toString()  : null;
        String cardNameFilter = names.length() > 0 ? names.toString() : null;
        if (jobFilter == null && cardNameFilter == null) return null;
        // "Add all …" is mandatory, not a cap: every revealed card matching the filters goes to
        // hand, so it routes to the reveal that forces the take rather than to the "add up to"
        // prompt the singular "Add 1" form uses.
        boolean all = m.group("all") != null;
        String  desc = (all ? "all" : "1") + " ("
                + (jobFilter      != null ? "Job " + jobFilter           : "")
                + (jobFilter != null && cardNameFilter != null ? " | " : "")
                + (cardNameFilter != null ? "Card Name " + cardNameFilter : "")
                + ")";
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — add " + desc + " to hand, rest to bottom");
            if (all) ctx.revealTopAddAllMatchingRestBottom(n, jobFilter, null, cardNameFilter, null);
            // Mandatory unconditionally, not off a group: this pattern spells the singular arm as a
            // bare "1" with no "up to" alternative, so there is nothing to read — the same reason
            // the two remove families hardcode it.
            else     ctx.revealTopAddUpToMatchingRestBottom(n, 1, jobFilter, null, cardNameFilter,
                    null, -1, null, null, true);
        };
    }
    /**
     * {@link ActionResolverPatterns#REVEAL_ADD_THEN}: the reveal, then the effect after "Then,".
     * Claimed only when both halves read, so neither can run without the other.
     */
    static Consumer<GameContext> tryParseRevealAddThen(String text, CardData source, int xValue) {
        Matcher m = REVEAL_ADD_THEN.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> reveal = parse(m.group("reveal").trim(), source, xValue);
        Consumer<GameContext> then   = parse(m.group("then").trim(), source, xValue);
        if (reveal == null || then == null) return null;
        return ctx -> {
            reveal.accept(ctx);
            then.accept(ctx);
        };
    }

    static Consumer<GameContext> tryParseRevealTopNTypeToHand(String text) {
        String s = stripRestrictionSentences(text);
        Matcher m = REVEAL_TOP_N_TYPE_TO_HAND.matcher(s.isEmpty() ? text : s);
        if (!m.find()) return null;
        int n = Integer.parseInt(m.group("n"));
        int max = Integer.parseInt(m.group("max"));
        // The untyped arm restricts on cost alone, so it passes no type filter at all — every
        // filter null means "any card" downstream, with maxCost doing the selecting.
        boolean anyCard = m.group("anycard") != null;
        // Normalise plural → singular (e.g. "Monsters" → "Monster")
        String typeFilter = anyCard ? null : m.group("type").replaceAll("(?i)s$", "");
        String costRaw = anyCard ? m.group("anycost") : m.group("cost");
        boolean mustAdd = m.group("upto") == null;
        if (!anyCard && "more".equalsIgnoreCase(m.group("costdir"))) {
            int minCost = Integer.parseInt(costRaw);
            return ctx -> {
                ctx.logEntry("Effect: Reveal top " + n + " — add " + (mustAdd ? "" : "up to ") + max + " "
                        + typeFilter + " of cost " + minCost + " or more to hand, rest to bottom");
                ctx.revealTopAddUpToTypeMinCostRestBottom(n, max, typeFilter, minCost, mustAdd);
            };
        }
        int maxCost = costRaw != null ? Integer.parseInt(costRaw) : -1;
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — add " + (mustAdd ? "" : "up to ") + max + " "
                    + (typeFilter != null ? typeFilter : "card")
                    + (maxCost >= 0 ? " of cost " + maxCost + " or less" : "") + " to hand, rest to bottom");
            ctx.revealTopAddUpToMatchingRestBottom(n, max, null, null, null, typeFilter, maxCost,
                    null, null, mustAdd);
        };
    }
    /**
     * A reveal-and-add followed by "If it is a &lt;filter&gt;, also &lt;payoff&gt;." — 18-038C Kytes,
     * "If it is a Category XII Character, also activate Kytes". The payoff reads the card the
     * reveal added ({@link GameContext#cardAddedToHandByLook}); nothing added, nothing more.
     */
    static Consumer<GameContext> tryParseRevealAddThenIfAddedIsAlso(String text, CardData source, int xValue) {
        Matcher m = REVEAL_ADD_THEN_IF_ADDED_IS_ALSO.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> reveal = parse(m.group("reveal").trim(), source, xValue);
        Consumer<GameContext> payoff = parse(m.group("payoff").trim() + ".", source, xValue);
        if (reveal == null || payoff == null) return null;
        final String elem = m.group("elem");
        final String cat  = m.group("cat");
        final String type = m.group("type").toLowerCase(Locale.ROOT);
        Predicate<CardData> matches = c -> {
            if (elem != null && !c.containsElement(elem)) return false;
            if (cat != null && !CardFilters.meetsCategoryFilter(c, cat)) return false;
            return switch (type) {
                case "character" -> c.isForward() || c.isBackup() || c.isMonster();
                case "forward"   -> c.isForward();
                case "backup"    -> c.isBackup();
                case "monster"   -> c.isMonster();
                case "summon"    -> c.isSummon();
                default          -> true;
            };
        };
        return ctx -> {
            reveal.accept(ctx);
            CardData added = ctx.cardAddedToHandByLook();
            if (added != null && matches.test(added)) payoff.accept(ctx);
            else ctx.logEntry("Effect: the added card does not qualify — no more");
        };
    }

    /**
     * "reveal the top N … Add all the Lightning cards and Category XVI cards among them to your hand
     * and put the rest of the cards into the Break Zone." — 29-095H Ramuh (XVI). Every filter must
     * read ("Fire cards", "Category X cards", "Forwards", "Card Name X"), or the text is declined.
     */
    static Consumer<GameContext> tryParseRevealTopAddAllMatchingRestBz(String text) {
        Matcher m = REVEAL_TOP_ADD_ALL_MATCHING_REST_BZ.matcher(text.trim());
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group("n"));
        String filters = m.group("filters").trim();
        Predicate<CardData> any = null;
        for (String part : filters.split("(?i)\\s+and\\s+")) {
            Predicate<CardData> p = revealAllFilter(part.trim());
            if (p == null) return null;
            any = any == null ? p : any.or(p);
        }
        final Predicate<CardData> matches = any;
        return ctx -> ctx.revealTopAddAllMatchingRestBz(n, matches, filters);
    }

    private static final Pattern REVEAL_ALL_FILTER = Pattern.compile(
        "(?i)^(?:(?<elem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?(?:Category\\s+(?<cat>\\S+)\\s+)?" +
        "(?<type>cards?|Characters?|Forwards?|Backups?|Monsters?|Summons?)$");

    /** One "Lightning cards" / "Category XVI cards" / "Card Name X" filter of the reveal above. */
    private static Predicate<CardData> revealAllFilter(String f) {
        Matcher name = Pattern.compile("(?i)^Card\\s+Name\\s+(.+)$").matcher(f);
        if (name.matches()) { String nm = name.group(1).trim(); return c -> CardFilters.meetsCardNameFilter(c, nm); }
        Matcher m = REVEAL_ALL_FILTER.matcher(f);
        if (!m.matches() || (m.group("elem") == null && m.group("cat") == null
                && m.group("type").toLowerCase(Locale.ROOT).startsWith("card"))) return null;
        String elem = m.group("elem"), cat = m.group("cat");
        String type = m.group("type").toLowerCase(Locale.ROOT).replaceAll("s$", "");
        return c -> (elem == null || c.containsElement(elem))
                && (cat == null || CardFilters.meetsCategoryFilter(c, cat))
                && switch (type) {
                    case "character" -> !c.isSummon();
                    case "forward"   -> c.isForward();
                    case "backup"    -> c.isBackup();
                    case "monster"   -> c.isMonster();
                    case "summon"    -> c.isSummon();
                    default          -> true;
                };
    }

    /** 15-120H Mind Flayer — see {@link ActionResolverPatterns#LOOK_OPP_TOP_REMOVE_ONE_CASTABLE}. */
    static Consumer<GameContext> tryParseLookOppTopRemoveOneCastable(String text) {
        Matcher m = LOOK_OPP_TOP_REMOVE_ONE_CASTABLE.matcher(text.trim());
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group("n"));
        boolean free = m.group("free") != null;
        return ctx -> ctx.lookOpponentTopRemoveOneCastableRestBottom(n, free);
    }

    static Consumer<GameContext> tryParseRevealTopNElementToHand(String text) {
        String s = stripRestrictionSentences(text);
        Matcher m = REVEAL_TOP_N_ELEMENT_TO_HAND.matcher(s.isEmpty() ? text : s);
        if (!m.find()) return null;
        int n = Integer.parseInt(m.group("n"));
        int max = Integer.parseInt(m.group("max"));
        // The element clause is a list ("Fire, Earth or Water"), and the filters downstream
        // read a bar-separated one, so the joiner is all that changes between the
        // single-element printings and Arc 18-035R's three.
        String normElement = elementListFilter(m.group("element"));
        String elementLabel = normElement.replace("|", "/");
        String cat = m.group("cat");
        // Mandatory unless "up to" is printed, which only 26-018H Phoenix (XVI) does.
        boolean mustAdd = m.group("upto") == null;
        if (cat != null) {
            // "Add M [Element] or Category [X] card" — element and category are alternatives.
            // The element is a disjunct (orElementFilter), not an AND-gate — "Water OR Category X".
            return ctx -> {
                ctx.logEntry("Effect: Reveal top " + n + " — add " + (mustAdd ? "" : "up to ") + max
                        + " " + elementLabel + " or Category " + cat + " to hand, rest to bottom");
                ctx.revealTopAddUpToMatchingRestBottom(n, max, null, cat, null, null, -1, null,
                        normElement, mustAdd);
            };
        }
        String typeRaw = m.group("type");
        String typeFilter = typeRaw != null ? cap(typeRaw.replaceAll("(?i)s$", "")) : null;
        // "Add M [Element] [Type]" — the element is an AND-gate on the type (e.g. "Fire Forward").
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — add " + (mustAdd ? "" : "up to ") + max + " "
                    + elementLabel + (typeFilter != null ? " " + typeFilter : " card") + "(s) to hand, rest to bottom");
            ctx.revealTopAddUpToMatchingRestBottom(n, max, null, null, null, typeFilter, -1,
                    normElement, null, mustAdd);
        };
    }
    /**
     * Parses "Reveal the top N cards of your deck. Add up to M [filtered] among them to your hand.
     * Then shuffle the other cards and return them to the bottom of your deck." — Bartz 27-110H,
     * Ace 9-003L.
     *
     * <p>The leftovers are randomised rather than ordered by the player; see
     * {@link GameContext#revealTopAddUpToMatchingRestShuffledBottom}.
     */
    /**
     * Parses Chaos Advent 27-006R's "Reveal the top N cards of your deck. Play up to M Category C
     * [Type] among them onto the field. Then, shuffle the other cards revealed and return them to
     * the bottom of your deck. The [Type]'s Element becomes E and it gains Job J."
     */
    static Consumer<GameContext> tryParseRevealPlayCategoryTypeRestShuffledBottomGrantElementJob(String text) {
        Matcher m = REVEAL_PLAY_CATEGORY_TYPE_REST_SHUFFLED_BOTTOM_GRANT_ELEMENT_JOB.matcher(text.trim());
        if (!m.matches()) return null;
        int n    = Integer.parseInt(m.group("n"));
        int max  = Integer.parseInt(m.group("max"));
        String cat     = m.group("cat");
        String type    = cap(m.group("type"));
        String element = cap(m.group("element"));
        String job     = m.group("job").trim();
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — play up to " + max + " Category " + cat
                    + " " + type + ", shuffle the rest under the deck; it becomes " + element
                    + " and gains Job " + job);
            ctx.revealTopNPlayCategoryTypeRestShuffledBottomGrantElementJob(n, max, cat, type, element, job);
        };
    }
    /**
     * Parses Shinryu 14-115L's "Reveal the top card of opponent's deck. If it is a Forward, all the
     * Forwards opponent controls lose 7000 power until the end of the turn. If it is not a Forward,
     * draw 2 cards."
     *
     * <p>Returns {@code null} unless both branches parse and both name the same type — a text
     * asking about two different types is two conditions, not one either/or.
     */
    static Consumer<GameContext> tryParseRevealOpponentTopBranchOnType(String text) {
        Matcher m = REVEAL_OPPONENT_TOP_BRANCH_ON_TYPE.matcher(text.trim());
        if (!m.matches()) return null;
        String type = cap(m.group("type"));
        if (!type.equalsIgnoreCase(m.group("type2"))) return null;
        Consumer<GameContext> thenFn = parse(m.group("then").trim(), null);
        Consumer<GameContext> elseFn = parse(m.group("otherwise").trim(), null);
        if (thenFn == null || elseFn == null) return null;
        return ctx -> {
            if (ctx.revealOpponentTopCardIsType(type)) thenFn.accept(ctx);
            else                                       elseFn.accept(ctx);
        };
    }
    /**
     * Parses Setzer 29-103H's "Reveal the top N cards of your deck. Remove 1 card with Warp among
     * them from the game and place M Warp Counter(s) on it. Then shuffle the other cards and
     * return them to the bottom of your deck."
     */
    static Consumer<GameContext> tryParseRevealTopNRemoveWarpCardPlaceCountersRestShuffledBottom(String text) {
        Matcher m = REVEAL_TOP_N_REMOVE_WARP_CARD_PLACE_COUNTERS_REST_SHUFFLED_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        int n        = Integer.parseInt(m.group("n"));
        int counters = Integer.parseInt(m.group("counters"));
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — remove 1 card with Warp from the game with "
                    + counters + " Warp Counter(s), shuffle the rest under the deck");
            ctx.revealTopNRemoveWarpCardPlaceCountersRestShuffledBottom(n, counters);
        };
    }
    static Consumer<GameContext> tryParseRevealTopNAddUpToMatchingRestShuffledBottom(String text) {
        Matcher m = REVEAL_TOP_N_ADD_UP_TO_MATCHING_REST_SHUFFLED_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        int n   = Integer.parseInt(m.group("n"));
        int max = Integer.parseInt(m.group("max"));
        String cat     = m.group("cat");
        String job     = m.group("job");
        String exclude = m.group("exclude");
        String typeRaw = m.group("type");
        String type    = typeRaw != null ? cap(typeRaw.replaceAll("(?i)s$", "")) : null;
        String what = (job != null ? "Job " + job + " " : "")
                + (cat != null ? "Category " + cat + " " : "")
                + (type != null ? type : "card")
                + (exclude != null ? " (excl. Card Name " + exclude + ")" : "");
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — add up to " + max + " " + what
                    + " to hand, shuffle the rest under the deck");
            ctx.revealTopAddUpToMatchingRestShuffledBottom(n, max, job, cat, type, exclude);
        };
    }
    /**
     * Parses "Reveal the top N cards of your deck. Add up to M [Category X] [Type] among them to
     * your hand and put the rest of the cards into the Break Zone." — Nael 9-014L and family.
     *
     * <p>A plural type is singularised for the filter ("Forwards" is a count, "Forward" is what a
     * card is), and a bare "cards" leaves the filter null so everything revealed may be taken.
     */
    static Consumer<GameContext> tryParseRevealTopNAddUpToMatchingRestBz(String text) {
        Matcher m = REVEAL_TOP_N_ADD_UP_TO_MATCHING_REST_BZ.matcher(text.trim());
        if (!m.matches()) return null;
        int n   = Integer.parseInt(m.group("n"));
        int max = Integer.parseInt(m.group("max"));
        String cat     = m.group("cat");
        String typeRaw = m.group("type");
        String type    = typeRaw != null ? cap(typeRaw.replaceAll("(?i)s$", "")) : null;
        String what = (cat != null ? "Category " + cat + " " : "") + (type != null ? type : "card");
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — add up to " + max + " " + what
                    + "(s) to hand, rest to Break Zone");
            ctx.revealTopAddUpToMatchingRestBz(n, max, cat, type);
        };
    }
    static Consumer<GameContext> tryParseRevealTopNAddUpToExcludingNameRestBz(String text) {
        Matcher m = REVEAL_TOP_N_ADD_UP_TO_EXCLUDING_NAME_REST_BZ.matcher(text.trim());
        if (!m.find()) return null;
        int n = Integer.parseInt(m.group("n"));
        int max = Integer.parseInt(m.group("max"));
        String name = m.group("name").trim();
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — add up to " + max
                    + " (excl. Card Name " + name + ") to hand, rest to Break Zone");
            ctx.revealTopAddUpToExcludingNameRestBz(n, max, name);
        };
    }
    /**
     * Parses "Reveal the top N cards of your deck. Add up to 1 [Element] card and up to 1 [Element]
     * card among them to your hand and [return the other cards to the bottom of your deck in any
     * order | put the rest of the cards into the Break Zone]." -- Shantotto 14-067H, Terra 27-014H,
     * Cindy 27-063H.
     *
     * <p>One allowance per printed Element rather than one count over an Element list: revealing
     * two Wind cards and no Earth one takes a single card, not two. Terra and Cindy each print a
     * second allowance naming two Elements ("up to 1 Wind or Lightning card"), which is an
     * alternation <em>inside</em> one allowance -- so the list is a conjunction of disjunctions,
     * and both levels have to survive to the executor.
     *
     * <p>An allowance may name a card type instead (Fickblix 30-044L: "up to 1 Forward and up to 1
     * Monster"), and "Multi-Element" is an Element here (Cid Garlond 30-079C).
     *
     * <p>Declines a single allowance, which is one filter with a count and is read by the flat
     * reveals after this one — all but Edgar 30-003H's "up to 2 Fire cards … put the rest of the
     * cards into the Break Zone", the one single-allowance shape none of them reads: the Break
     * Zone reveal takes a Category or a type, never an Element.
     */
    static Consumer<GameContext> tryParseRevealTopNAddPerElementQuota(String text) {
        Matcher m = REVEAL_TOP_N_ADD_PER_ELEMENT_QUOTA.matcher(text.trim());
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group("n"));
        boolean restToBz = m.group("bz") != null;
        List<RevealQuota> quotas = new ArrayList<>();
        Matcher q = REVEAL_ONE_PER_ELEMENT_QUOTA.matcher(m.group("quotas"));
        while (q.find()) {
            int count = Integer.parseInt(q.group("count"));
            quotas.add(q.group("type") != null
                    ? new RevealQuota(count, null, cap(q.group("type")))
                    : new RevealQuota(count, elementListFilter(q.group("elems"))));
        }
        if (quotas.isEmpty()) return null;
        if (quotas.size() == 1 && !(restToBz && quotas.get(0).elementFilter() != null)) return null;
        String desc = RevealQuota.describeAll(quotas);
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — add " + desc + " to hand, rest to "
                    + (restToBz ? "Break Zone" : "bottom"));
            ctx.revealTopAddPerElementQuota(n, quotas, restToBz);
        };
    }
    /**
     * Parses "Reveal the top N cards of your deck. Add 1 [Type], 1 [Type], and 1 [Type] among them
     * to your hand, and put the rest of the cards into the Break Zone." — 10-138S Ramza.
     *
     * <p>One quota per printed card type rather than one count over a single filter: revealing two
     * Forwards and a Backup takes one of each, not two Forwards. The list is kept as printed rather
     * than de-duplicated, so a text naming a type twice would ask for two of it.
     *
     * <p>Returns {@code null} when fewer than two quotas survive, which cannot happen against the
     * pattern (its list requires at least two) but keeps the parser honest about what it needs.
     */
    static Consumer<GameContext> tryParseRevealTopNAddOnePerTypeRestBz(String text) {
        Matcher m = REVEAL_TOP_N_ADD_ONE_PER_TYPE_REST_BZ.matcher(text.trim());
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group("n"));
        List<String> types = new ArrayList<>();
        Matcher q = REVEAL_ONE_PER_TYPE_QUOTA.matcher(m.group("types"));
        while (q.find()) types.add(cap(q.group("type")));
        if (types.size() < 2) return null;
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — add 1 "
                    + String.join(", 1 ", types) + " to hand, rest to Break Zone");
            ctx.revealTopAddOnePerTypeToHandRestBz(n, types);
        };
    }

    /**
     * Parses "Reveal the top N cards of your deck. Add M [filter] among them to your hand or play
     * K [filter] among them onto the field, and [rest]." — Serah 17-031L, Garuda (XVI) 29-046L and
     * Yuri 16-061R.
     *
     * <p>Declines anything but one card per branch. Every printing says "1" on both sides, and the
     * dialog that resolves this is built around a single pick: it locks every other button once one
     * is pressed, so a text asking for two would silently get one.
     */
    static Consumer<GameContext> tryParseRevealAddToHandOrPlayOntoField(String text) {
        Matcher m = REVEAL_ADD_TO_HAND_OR_PLAY_ONTO_FIELD.matcher(text.trim());
        if (!m.matches()) return null;
        int n        = Integer.parseInt(m.group("n"));
        int handMax  = Integer.parseInt(m.group("handmax"));
        int fieldMax = Integer.parseInt(m.group("fieldmax"));
        if (handMax != 1 || fieldMax != 1) return null;
        RevealBranch hand  = revealBranch(m, handMax,  "hand");
        RevealBranch field = revealBranch(m, fieldMax, "field");
        RevealRest rest = m.group("bz") != null ? RevealRest.BREAK_ZONE : RevealRest.BOTTOM;
        String logDesc = "Reveal top " + n + " — add " + hand.describe() + " to hand OR play "
                + field.describe() + " onto field; rest to "
                + (rest == RevealRest.BREAK_ZONE ? "Break Zone" : "bottom");
        return ctx -> {
            ctx.logEntry("Effect: " + logDesc);
            ctx.revealTopNAddToHandOrPlayOntoField(n, hand, field, rest);
        };
    }

    /** 26-002R Ayame — see {@link ActionResolverPatterns#REVEAL_PLAY_ONTO_FIELD_AND_ADD_TO_HAND}. */
    static Consumer<GameContext> tryParseRevealPlayOntoFieldAndAddToHand(String text) {
        Matcher m = REVEAL_PLAY_ONTO_FIELD_AND_ADD_TO_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group("n"));
        RevealBranch field = new RevealBranch(1, null, "Character", m.group("fieldjob").trim(),
                Integer.parseInt(m.group("fieldcost")), "less", m.group("fieldname").trim());
        RevealBranch hand  = new RevealBranch(1, null, "Character", m.group("handjob").trim(),
                Integer.parseInt(m.group("handcost")), "less", m.group("handname").trim());
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + n + " — play up to " + field.describe()
                    + " onto field and add up to " + hand.describe() + " to hand; rest to bottom");
            ctx.revealTopNPlayOntoFieldAndAddToHand(n, field, hand, RevealRest.BOTTOM);
        };
    }

    /**
     * One side of {@link ActionResolverPatterns#REVEAL_ADD_TO_HAND_OR_PLAY_ONTO_FIELD}, read off
     * the groups named for it. Both sides carry the same filters, so they are read by the same
     * code and only the group prefix differs.
     */
    private static RevealBranch revealBranch(Matcher m, int max, String side) {
        String cost = m.group(side + "cost");
        return new RevealBranch(max,
                m.group(side + "elem") != null ? cap(m.group(side + "elem")) : null,
                cap(m.group(side + "type")),
                m.group(side + "job") != null ? m.group(side + "job").trim() : null,
                cost != null ? Integer.parseInt(cost) : -1,
                // No "or less" beside the number means the card printed an exact cost, which is
                // what a null comparator reads as everywhere else in the engine.
                cost != null && m.group(side + "costless") != null ? "less" : null);
    }
    static Consumer<GameContext> tryParseLookTopDeckOptionallyBreak(String text) {
        if (!LOOK_TOP_DECK_OPTIONALLY_BREAK.matcher(text).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Look at top of deck — may put into Break Zone");
            ctx.lookAtTopDeck(new LookConfig(1, LookConfig.LookAction.BREAK_OR_KEEP));
        };
    }
    static Consumer<GameContext> tryParseLookTopDeckBottomOrKeep(String text) {
        if (!LOOK_TOP_DECK_BOTTOM_OR_KEEP.matcher(text).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Look at top of deck — may place at bottom");
            ctx.lookAtTopDeck(new LookConfig(1, LookConfig.LookAction.BOTTOM_OR_KEEP));
        };
    }
    static Consumer<GameContext> tryParseLookTopDeckReturnTopOrdered(String text) {
        Matcher m = LOOK_TOP_DECK_RETURN_TOP_ORDERED.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Look at top " + count + " card(s) — return to top in any order");
            ctx.lookAtTopDeck(new LookConfig(count, LookConfig.LookAction.RETURN_TOP_ORDERED));
        };
    }
    /**
     * Parses 27-053C Lehko Habhoka's board-scaled look: the count is however many qualifying cards
     * the ability's controller has on the field when it resolves.
     *
     * <p>Counted at resolution rather than at parse time, which is what makes the source card
     * itself part of the total -- Lehko Habhoka is a Backup, and its own "enters the field"
     * trigger resolves with it already seated.
     */
    static Consumer<GameContext> tryParseLookSelfFieldScaleAddToHandRestBottom(String text) {
        Matcher m = LOOK_SELF_FIELD_SCALE_ADD_TO_HAND_REST_BOTTOM.matcher(text);
        if (!m.find()) return null;
        boolean reveal  = isRevealWording(m.group("verb"));
        String  element = m.group("element");
        String  typeRaw = m.group("type");
        String  type    = typeRaw.toLowerCase(Locale.ROOT);
        boolean inclFwd = type.startsWith("forward") || type.startsWith("character");
        boolean inclBkp = type.startsWith("backup")  || type.startsWith("character");
        boolean inclMon = type.startsWith("monster") || type.startsWith("character");
        String  label   = (element != null ? element + " " : "") + typeRaw + " you control";
        return ctx -> {
            int count = ctx.countSelfFieldCards(inclFwd, inclBkp, inclMon, null, null, null, element);
            if (count <= 0) {
                ctx.logEntry("Effect: no " + label + " -- nothing to look at");
                return;
            }
            ctx.logEntry("Effect: " + (reveal ? "Reveal" : "Look at") + " top " + count
                    + " card(s) (" + label + ") -- add 1 to hand, return rest to bottom");
            ctx.lookAtTopDeck(new LookConfig(
                    count, LookConfig.LookAction.ADD_TO_HAND_REST_BOTTOM, null, null, reveal));
        };
    }
    static Consumer<GameContext> tryParseLookTopDeckAddToHandRestBottom(String text) {
        Matcher m = LOOK_TOP_DECK_ADD_TO_HAND_REST_BOTTOM.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        boolean reveal = isRevealWording(m.group("verb"));
        String tail = text.substring(m.end()).trim();
        LookConfig plain  = new LookConfig(count, LookConfig.LookAction.ADD_TO_HAND_REST_BOTTOM, null, null, reveal);
        LookConfig config = ADDED_CARD_EX_BURST_RIDER.matcher(tail).matches() ? plain.wantingExBurst() : plain;
        Consumer<GameContext> look = ctx -> {
            ctx.logEntry("Effect: " + (reveal ? "Reveal" : "Look at") + " top " + count
                    + " card(s) — add 1 to hand, return rest to bottom");
            ctx.lookAtTopDeck(config);
        };
        if (tail.isEmpty()) return look;
        // Any other rider on this clause is declined rather than dropped: reporting the whole
        // ability as unparsed beats running half of it. 23-064R Golem's rider — "If you added a
        // Forward to your hand, deal the chosen Forward damage equal to the power of the added
        // Forward" — is read by the Choose chain instead, which claims the card ahead of here
        // because its text opens with the choose.
        if (!ADDED_CARD_EX_BURST_RIDER.matcher(tail).matches()) return null;
        return look.andThen(ctx -> {
            ctx.logEntry("Effect: added card's EX Burst may be put on the stack");
            ctx.triggerExBurstOfCardAddedToHand();
        });
    }
    /**
     * {@link ActionResolverPatterns#LOOK_TOP_DECK_ONE_TO_BREAK_REST_BOTTOM}: the look, then the rider
     * if the card put into the Break Zone is of the Job. Declines when the rider's effect does not
     * parse, so the look is never run without it.
     */
    static Consumer<GameContext> tryParseLookTopDeckOneToBreakRestBottom(String text, CardData source) {
        Matcher m = LOOK_TOP_DECK_ONE_TO_BREAK_REST_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        int count = Integer.parseInt(m.group("count"));
        String job = m.group("job") != null ? m.group("job").trim() : null;
        Consumer<GameContext> rider = null;
        if (job != null) {
            String eff = m.group("eff").trim();
            rider = parse(Character.toUpperCase(eff.charAt(0)) + eff.substring(1) + ".", source);
            if (rider == null) return null;
        }
        final Consumer<GameContext> payoff = rider;
        return ctx -> {
            ctx.logEntry("Effect: Look at top " + count + " card(s) — 1 to Break Zone, return rest to bottom");
            ctx.lookAtTopDeck(new LookConfig(count, LookConfig.LookAction.ONE_TO_BREAK_REST_BOTTOM)
                    .withBreakJob(job));
            if (payoff == null) return;
            CardData broken = ctx.lastLookPutIntoBreakZone();
            if (broken != null && CardFilters.meetsJobFilter(broken, job)) {
                ctx.logEntry("Effect: " + broken.name() + " is a Job " + job);
                payoff.accept(ctx);
            } else {
                ctx.logEntry("Effect: the card put into the Break Zone is not a Job " + job);
            }
        };
    }
    static Consumer<GameContext> tryParseLookTopDeckAddToHandOneToBreakRestBottom(String text) {
        Matcher m = LOOK_TOP_DECK_ADD_TO_HAND_ONE_TO_BREAK_REST_BOTTOM.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Look at top " + count + " card(s) — add 1 to hand, 1 to Break Zone, return rest to bottom");
            ctx.lookAtTopDeck(new LookConfig(count, LookConfig.LookAction.ADD_TO_HAND_ONE_TO_BREAK_REST_BOTTOM));
        };
    }
    /**
     * Parses 21-109C Astrologian's "Add 1 card among them to your hand and put 1 card at the bottom
     * of your deck, then put the remaining card on top of your deck."
     */
    static Consumer<GameContext> tryParseLookTopDeckAddToHandOneToBottomRestTop(String text) {
        Matcher m = LOOK_TOP_DECK_ADD_TO_HAND_ONE_TO_BOTTOM_REST_TOP.matcher(text.trim());
        if (!m.matches()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Look at top " + count
                    + " card(s) — add 1 to hand, 1 to the bottom, the rest back on top");
            ctx.lookAtTopDeck(new LookConfig(
                    count, LookConfig.LookAction.ADD_TO_HAND_ONE_TO_BOTTOM_REST_TOP));
        };
    }
    static Consumer<GameContext> tryParseLookTopDeckAddToHandRestBreak(String text) {
        Matcher m = LOOK_TOP_DECK_ADD_TO_HAND_REST_BREAK.matcher(text);
        if (!m.find()) return null;
        int     count    = Integer.parseInt(m.group("count"));
        String  element  = m.group("element");
        String  category = m.group("category");
        boolean reveal   = isRevealWording(m.group("verb"));
        int     handCount = Integer.parseInt(m.group("hand"));
        LookConfig config = new LookConfig(
                count, LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, element, category, reveal,
                handCount);
        String label = config.handFilterLabel();
        String filterLabel = label != null ? " (" + label + ")" : "";
        return ctx -> {
            ctx.logEntry("Effect: " + (reveal ? "Reveal" : "Look at") + " top " + count
                    + " card(s) — add " + handCount + filterLabel + " to hand, rest to Break Zone");
            ctx.lookAtTopDeck(config);
        };
    }
    /**
     * Parses "Reveal the top card of your deck. If it is a [Type], add it to your hand. If it is
     * not a [Type], put it at the top or bottom of your deck." — 16-115H Sarah (MOBIUS).
     *
     * <p>Kept whole rather than composed from its three sentences: the second and third are two
     * branches of one decision on the card the first revealed, not three effects in sequence.
     */
    static Consumer<GameContext> tryParseRevealTopToHandIfTypeElseTopOrBottom(String text) {
        Matcher m = REVEAL_TOP_TO_HAND_IF_TYPE_ELSE_TOP_OR_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        String type = m.group("type").trim();
        return ctx -> {
            ctx.logEntry("Effect: Reveal top card — a " + type + " goes to hand, anything else to "
                    + "the top or bottom of the deck");
            ctx.revealTopAddToHandIfType(type);
        };
    }
    static Consumer<GameContext> tryParseLookTopDeckTopOrBottom(String text, CardData source) {
        Matcher m = LOOK_TOP_DECK_TOP_OR_BOTTOM.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        Matcher taken = THEN_REVEALS_FOR_HAND.matcher(text.substring(m.end()));
        String element = taken.find() ? taken.group("element") : null;
        Consumer<GameContext> look = ctx -> {
            ctx.logEntry("Effect: Look at top " + count + " card(s) — return to top or bottom in any order");
            ctx.lookAtTopDeck(new LookConfig(count, LookConfig.LookAction.TOP_OR_BOTTOM_ORDERED, element));
        };
        return appendThenClause(look, text.substring(m.end()), source);
    }
    static Consumer<GameContext> tryParseLookTopDeckPickOneTopRestBottom(String text) {
        Matcher m = LOOK_TOP_DECK_PICK_ONE_TOP_REST_BOTTOM.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Look at top " + count + " card(s) — pick 1 on top, rest to bottom");
            ctx.lookAtTopDeck(new LookConfig(count, LookConfig.LookAction.PICK_ONE_TOP_REST_BOTTOM));
        };
    }
    /**
     * Parses 12-095R Keiss' "Look at the top card of your deck and your opponent's deck. Put them
     * on the top or bottom of the respective decks."
     *
     * <p>Resolved as two ordinary top-or-bottom looks rather than one two-deck effect. "Respective"
     * means each card returns to its own deck, so there is nothing about the pair that has to be
     * decided together — and one deck at a time is what the look machinery, and the arrangement it
     * sends over the wire, are built around. The controller decides both; the second look is simply
     * pointed at the other side of the table.
     */
    static Consumer<GameContext> tryParseLookTopBothDecksTopOrBottom(String text) {
        if (!LOOK_TOP_BOTH_DECKS_TOP_OR_BOTTOM.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Look at the top card of both decks — each goes back on top or at "
                    + "the bottom of its own deck");
            ctx.lookAtTopDeck(new LookConfig(1, LookConfig.LookAction.BOTTOM_OR_KEEP,
                    null, null, false, 1, false));
            ctx.lookAtTopDeck(new LookConfig(1, LookConfig.LookAction.BOTTOM_OR_KEEP,
                    null, null, false, 1, true));
        };
    }
    static Consumer<GameContext> tryParseLookTopDeckPeek(String text) {
        // Stripped first because the pattern is anchored: 5-154S Yeul prints "You can only use this
        // ability once per turn" after the peek, and a usage restriction is not a second effect.
        String s = stripRestrictionSentences(text);
        Matcher m = LOOK_TOP_DECK_PEEK.matcher(s.isEmpty() ? text : s);
        if (!m.matches()) return null;
        String countStr = m.group("count");
        int count = (countStr != null) ? Integer.parseInt(countStr) : 1;
        return ctx -> {
            ctx.logEntry("Effect: Look at top " + count + " card(s) of deck");
            ctx.lookAtTopDeck(new LookConfig(count, LookConfig.LookAction.PEEK));
        };
    }
    static Consumer<GameContext> tryParseRevealTopBreakSameCostAddToHand(String text) {
        if (!REVEAL_TOP_BREAK_SAME_COST_ADD_TO_HAND.matcher(text.trim()).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Reveal top of deck — break all opponent Forwards with same cost, add revealed card to hand");
            ctx.revealTopBreakSameCostAddToHand();
        };
    }
    static Consumer<GameContext> tryParseLookTopDeckCastSummonFreeRestBottom(String text, int xValue) {
        Matcher m = LOOK_TOP_DECK_CAST_SUMMON_FREE_REST_BOTTOM.matcher(text.trim());
        if (!m.find()) return null;
        String countStr = m.group("count");
        String costStr  = m.group("cost");
        final int count   = countStr.equalsIgnoreCase("X") ? xValue : Integer.parseInt(countStr);
        // Exactly one of the two restrictions is present — the pattern requires it — so a null cost
        // means the Element arm matched and vice versa.
        final int maxCost = costStr == null ? -1
                : costStr.equalsIgnoreCase("X") ? xValue : Integer.parseInt(costStr);
        // "other than Light and Dark" lists two Elements a card is disqualified by, so the "and"
        // is the same list separator the shared helper reads as "or" — normalised here rather than
        // in elementListFilter, where an "and" between Elements does not always mean a list.
        final String exclElem = m.group("exclelem") != null
                ? elementListFilter(m.group("exclelem").replaceAll("(?i)\\s+and\\s+", " or ")) : null;
        String what = "1 Summon " + (exclElem != null
                ? "(not " + exclElem.replace("|", "/") + ")" : "(cost " + maxCost + " or less)");
        return ctx -> {
            ctx.logEntry("Effect: Look at top " + count + " card(s) — reveal/cast " + what
                    + " for free, shuffle rest to bottom");
            ctx.lookAtTopDeckCastFreeRestBottom(count, maxCost, exclElem, true, false);
        };
    }
    /**
     * Parses "Look at the top N cards of your deck. Cast 1 card among them without paying the cost
     * and return the other cards to the bottom of your deck in any order." — 16-126R Leo.
     *
     * <p>Unrestricted and untyped, unlike every other printing of the free cast, and its leftovers
     * are ordered by the player rather than shuffled — the three differences the shared primitive
     * takes as parameters.
     */
    static Consumer<GameContext> tryParseLookTopDeckCastAnyFreeRestBottomOrdered(String text) {
        Matcher m = LOOK_TOP_DECK_CAST_ANY_FREE_REST_BOTTOM_ORDERED.matcher(text.trim());
        if (!m.matches()) return null;
        final int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Look at top " + count
                    + " card(s) — cast 1 card for free, return the rest to the bottom in any order");
            ctx.lookAtTopDeckCastFreeRestBottom(count, -1, null, false, true);
        };
    }
    /**
     * Parses "Reveal the top N cards of your deck. Remove 1 [Category X] card among them from the
     * game and return the other cards to the bottom of your deck in any order. You can cast it at
     * any time you could normally cast it this turn." — Snow 18-109C, Warrior of Light 20-004C.
     *
     * <p>One effect rather than three: the removal exists to make the card castable, and the
     * leftovers going to the bottom is the same interaction the player is already arranging. See
     * the pattern's own note for why this must be dispatched ahead of
     * {@code tryParseRemoveNamedFromGame}.
     */
    static Consumer<GameContext> tryParseRevealTopNRfgOneCastableRestBottom(String text) {
        // End-anchored, so Helena Leonis 22-052H's trailing "You can only use this ability during
        // your turn and only once per turn." would defeat it. The restriction is captured as a flag
        // on the ability and gated at activation, so matching the stripped text loses nothing —
        // the same treatment the field-ability parsers give their own trailing restrictions.
        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;
        Matcher m = REVEAL_TOP_N_RFG_ONE_CASTABLE_REST_BOTTOM.matcher(matchOn.trim());
        if (!m.matches()) return null;
        int    reveal    = Integer.parseInt(m.group("reveal"));
        String category  = m.group("category") != null ? m.group("category").trim() : null;
        int    reduction = m.group("reduction") != null ? Integer.parseInt(m.group("reduction")) : 0;
        return ctx -> {
            ctx.logEntry("Effect: Reveal top " + reveal + " — remove 1 "
                    + (category != null ? "Category " + category + " " : "")
                    + "card from the game (castable this turn"
                    + (reduction > 0 ? ", cost -" + reduction : "") + "), rest to bottom");
            ctx.revealTopNRemoveOneFromGameCastableThisTurnRestBottom(reveal, category, reduction);
        };
    }
    /**
     * Parses "Remove the top [N cards|card] of your deck from the game. You can cast [it|them] …
     * this turn. [The cost required to cast it is reduced by M (it cannot become 0).]" —
     * 29-008L Zidane, 18-030H Physalis, 25-034L Lenne, 17-040C Mog (XIII-2).
     *
     * <p><b>Must precede {@link #tryParseRemoveTopOfDeckFromGame}</b>, which matches with
     * {@code find()} and stops at the first full stop: it claimed all four printings off their
     * opening sentence and dropped the permission that is the whole point of the removal, leaving
     * cards in the removed-from-game zone that could never be cast.
     */
    static Consumer<GameContext> tryParseRemoveTopOfDeckRfgCastableThisTurn(String text, CardData source) {
        Matcher m = REMOVE_TOP_OF_DECK_RFG_CASTABLE_THIS_TURN.matcher(text.trim());
        if (!m.lookingAt()) return null;
        String countStr = m.group("count");
        final int count = countStr != null ? Integer.parseInt(countStr) : 1;
        final int reduction = m.group("reduction") != null ? Integer.parseInt(m.group("reduction")) : 0;
        final boolean floorAtOne = m.group("floor") != null;
        final String category = m.group("cat");
        if (category != null) {
            return ctx -> {
                ctx.logEntry("Effect: Remove top " + count + " card(s) of deck from game — castable"
                        + " this turn if Category " + category);
                ctx.removeTopCardsOfDeckFromGameCastableThisTurn(count, source, reduction, floorAtOne, category);
            };
        }
        return ctx -> {
            ctx.logEntry("Effect: Remove top " + count + " card(s) of deck from game — castable"
                    + " this turn" + (reduction > 0 ? " (cost -" + reduction
                    + (floorAtOne ? ", not below 1" : "") + ")" : ""));
            ctx.removeTopCardsOfDeckFromGameCastableThisTurn(count, source, reduction, floorAtOne);
        };
    }
    static Consumer<GameContext> tryParseRemoveTopOfDeckFromGame(String text, CardData source) {
        Matcher m = REMOVE_TOP_OF_DECK_FROM_GAME.matcher(text);
        if (!m.find()) return null;
        String countStr = m.group("count");
        int count = (countStr != null) ? Integer.parseInt(countStr) : 1;
        if (m.group("left") != null) {
            int left = Integer.parseInt(m.group("left"));
            return ctx -> {
                int excess = Math.max(0, ctx.ownDeckSize() - left);
                ctx.logEntry("Effect: Remove the top card of deck from game until " + left + " are left ("
                        + excess + " removed)");
                ctx.removeTopCardsOfDeckFromGame(excess, source);
            };
        }
        return ctx -> {
            ctx.logEntry("Effect: Remove top " + count + " card(s) of deck from game");
            // Recorded against the source so a later ability on the same card can call them back
            // ("cards removed by the previous effect" — Libroarian 8-084R).
            ctx.removeTopCardsOfDeckFromGame(count, source);
        };
    }
    /**
     * Parses "Your opponent removes the top [card | N cards] of their deck from the game." — 30-011R
     * Blank, and the last sentence of 30-103L Ultima Weapon, which reaches here as its choose
     * followup's secondary. See {@link ActionResolverPatterns#OPP_REMOVES_TOP_OF_DECK_FROM_GAME}.
     */
    static Consumer<GameContext> tryParseOpponentRemovesTopOfDeckFromGame(String text) {
        Matcher m = OPP_REMOVES_TOP_OF_DECK_FROM_GAME.matcher(text);
        if (!m.matches()) return null;
        int count = m.group("count") != null ? Integer.parseInt(m.group("count")) : 1;
        return ctx -> {
            ctx.logEntry("Effect: Opponent removes the top " + count + " card(s) of their deck from the game");
            ctx.opponentRemovesTopCardsOfDeckFromGame(count);
        };
    }
    /**
     * Parses "Remove the top card of your deck from the game. If it's a Forward, &lt;effect&gt;" —
     * 1-131R Cait Sith. Both halves must parse; the payoff runs only when a card was removed and it
     * is of the named type.
     */
    static Consumer<GameContext> tryParseRemoveTopOfDeckThenIfItsType(String text, CardData source) {
        Matcher m = REMOVE_TOP_OF_DECK_THEN_IF_ITS_TYPE.matcher(text.trim());
        if (!m.matches()) return null;
        String effText = m.group("eff").trim();
        effText = Character.toUpperCase(effText.charAt(0)) + effText.substring(1);
        Consumer<GameContext> payoff = parse(effText, source);
        if (payoff == null) return null;
        String type = m.group("type");
        return ctx -> {
            ctx.logEntry("Effect: Remove top card of deck from game");
            List<CardData> removed = ctx.removeTopCardsOfDeckFromGame(1, source);
            CardData card = removed == null || removed.isEmpty() ? null : removed.get(0);
            if (card != null && type.equalsIgnoreCase(card.type())) {
                ctx.logEntry("Effect: " + card.name() + " is a " + type);
                payoff.accept(ctx);
            } else {
                ctx.logEntry("Effect: the removed card is not a " + type + " — no effect");
            }
        };
    }
    /**
     * Parses "Remove the top card of your deck from the game. If that card's cost is N or less, you
     * may cast it [without paying the cost] this turn." — 12-019R Amidatelion. The removal always
     * happens; the permission only for a card inside the bound.
     */
    static Consumer<GameContext> tryParseRemoveTopOfDeckThenIfCostMayCast(String text) {
        Matcher m = REMOVE_TOP_OF_DECK_THEN_IF_COST_MAY_CAST.matcher(text.trim());
        if (!m.matches()) return null;
        int bound = Integer.parseInt(m.group("cost"));
        boolean orLess = "less".equalsIgnoreCase(m.group("cmp"));
        boolean free = m.group("free") != null;
        return ctx -> {
            ctx.logEntry("Effect: Remove top card of deck from game");
            List<CardData> removed = ctx.removeTopCardsOfDeckFromGame(1, null);
            CardData card = removed == null || removed.isEmpty() ? null : removed.get(0);
            if (card == null) return;
            boolean within = orLess ? card.cost() <= bound : card.cost() >= bound;
            if (!within) {
                ctx.logEntry("Effect: " + card.name() + " costs " + card.cost() + " — not castable");
                return;
            }
            ctx.makeRemovedCardCastable(card, free, true);
        };
    }

    /**
     * Parses "remove the top card of your deck from the game. During this game, you can cast it at
     * any time you could normally cast it." — 27-015R Bakool Ja Ja. The permission lasts the game
     * and the cost is paid as normal.
     */
    static Consumer<GameContext> tryParseRemoveTopOfDeckCastableThisGame(String text) {
        if (!REMOVE_TOP_OF_DECK_CASTABLE_THIS_GAME.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Remove top card of deck from game — castable during this game");
            List<CardData> removed = ctx.removeTopCardsOfDeckFromGame(1, null);
            if (removed == null || removed.isEmpty()) return;
            ctx.makeRemovedCardCastable(removed.get(0), false, false);
        };
    }
    static Consumer<GameContext> tryParseShuffleDeck(String text) {
        if (!SHUFFLE_DECK.matcher(text).find()) return null;
        return ctx -> ctx.shuffleDeck();
    }

    /** 26-067H Eiko — see {@link ActionResolverPatterns#SHUFFLE_THEN_REVEAL_TOP_CAST_SUMMON_FREE_REST_BZ}. */
    static Consumer<GameContext> tryParseShuffleThenRevealTopCastSummonFreeRestBz(String text) {
        Matcher m = SHUFFLE_THEN_REVEAL_TOP_CAST_SUMMON_FREE_REST_BZ.matcher(text.trim());
        if (!m.matches()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Shuffle deck, reveal top " + count
                    + " — cast up to 1 Summon for free, rest to Break Zone");
            ctx.shuffleDeck();
            ctx.revealTopDeckCastUpToOneSummonFreeRestToBreakZone(count);
        };
    }

    /**
     * Parses "Shuffle your deck, then &lt;effect&gt;" — 16-020L Luso's "…, then reveal the top card
     * of your deck. If it is a Fire Character, you may play it onto the field."
     *
     * <p>Declines unless the tail parses, so the shuffle is never claimed alone.
     */
    static Consumer<GameContext> tryParseShuffleDeckThen(String text, CardData source) {
        Matcher m = SHUFFLE_DECK_THEN.matcher(text.trim());
        if (!m.matches()) return null;
        String rest = m.group("rest").trim();
        rest = Character.toUpperCase(rest.charAt(0)) + rest.substring(1);
        Consumer<GameContext> tail = parse(rest, source);
        if (tail == null) return null;
        return ctx -> {
            ctx.shuffleDeck();
            tail.accept(ctx);
        };
    }
    static Consumer<GameContext> tryParseOppRfpTopDeckCastable(String text) {
        Matcher m = OPP_RFP_TOPDECK_CASTABLE.matcher(text);
        if (!m.find()) return null;
        String costClause = m.group("cost") != null ? m.group("cost") : "";
        Matcher r = Pattern.compile("(?i)reduced\\s+by\\s+(\\d+)").matcher(costClause);
        final int reduction = r.find() ? Integer.parseInt(r.group(1)) : 0;
        final boolean anyElement = costClause.toLowerCase(java.util.Locale.ROOT).contains("any element");
        return ctx -> {
            ctx.logEntry("Effect: Opponent removes top deck card from game — you may cast it as your own"
                    + (reduction > 0 ? " (cost -" + reduction + ")" : "")
                    + (anyElement ? " [any Element]" : ""));
            ctx.opponentRfpTopDeckMakeCastable(reduction, anyElement);
        };
    }
    static Consumer<GameContext> tryParseOpponentCannotSearchThisTurn(String text) {
        if (!OPPONENT_CANNOT_SEARCH_THIS_TURN.matcher(text).find()) return null;
        return ctx -> ctx.setOpponentCannotSearchThisTurn();
    }
    static Consumer<GameContext> tryParseDualSearchJobAndTypeDontShareElements(String text) {
        Matcher m = DUAL_SEARCH_JOB_AND_TYPE_DONT_SHARE_ELEMENTS.matcher(text);
        if (!m.find()) return null;
        String job  = m.group("job").trim();
        String type = m.group("type").trim();
        return ctx -> {
            ctx.logEntry("Effect: Dual search — Job " + job + " and " + type + " (don't share elements) → hand");
            ctx.searchDeckJobAndTypeDontShareElements(job, type);
        };
    }
    static Consumer<GameContext> tryParseSearchElementOrCategoryCharsDiffCost(String text) {
        Matcher m = SEARCH_ELEMENT_OR_CATEGORY_CHARS_DIFF_COST.matcher(text);
        if (!m.find()) return null;
        String element  = m.group("element").trim();
        String category = m.group("category").trim();
        return ctx -> {
            ctx.logEntry("Effect: Search — 2 " + element + " Characters, 2 Category " + category
                    + " Characters, or 1 of each, each with a different cost → hand");
            ctx.searchDeckElementOrCategoryCharsDifferentCost(element, category);
        };
    }
    /** Parses "Search for N [Element] Summons each with a different cost and add them to your hand." */
    static Consumer<GameContext> tryParseSearchNElementSummonsDiffCost(String text) {
        Matcher m = SEARCH_N_ELEM_SUMMONS_DIFF_COST.matcher(text);
        if (!m.find()) return null;
        int    count   = Integer.parseInt(m.group("count"));
        String element = m.group("element").trim();
        return ctx -> {
            ctx.logEntry("Effect: Search — " + count + " " + element + " Summons, each different cost → hand");
            ctx.searchDeckNElementSummonsDifferentCost(count, element);
        };
    }
    /**
     * Parses "search for 1 Card Name X or [Type] and add it to your hand." — 11-053H Doned: the card
     * named, of any type, or any card of the type.
     */
    static Consumer<GameContext> tryParseSearchNamedCardOrType(String text) {
        Matcher m = SEARCH_NAMED_CARD_OR_TYPE_TO_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        String type = m.group("type").toLowerCase(Locale.ROOT);
        return ctx -> {
            ctx.logEntry("Effect: Search deck for 1 [Name " + name + "] or " + type + " → hand");
            ctx.searchDeckForNamedCardOrType(type.equals("forward"), type.equals("backup"),
                    type.equals("monster"), type.equals("summon"), -1, null, name, "hand", 1);
        };
    }

    /**
     * What an optional search asks before it runs ("You may search for …"). Named so that an
     * accepted EX Burst opening with that search can recognise its prompt and answer it: see
     * {@link GameContextImpl#promptYouMay}.
     */
    static final String MAY_SEARCH_PROMPT = "Search your deck? Declining means you did not search.";

    static Consumer<GameContext> tryParseSearchDeck(String text, CardData source, int xValue) {
        // Lifted off before the identity groups read the text — see SEARCH_WITH_DIFFERENT_NAMES.
        PickGate gate = PickGate.ANY;
        if (SEARCH_WITH_DIFFERENT_NAMES.matcher(text).find()) {
            gate = PickGate.DISTINCT_NAMES;
            text = SEARCH_WITH_DIFFERENT_NAMES.matcher(text).replaceFirst("");
        }
        if (SEARCH_EACH_WITH_A_DIFFERENT_COST.matcher(text).find()) {
            if (gate != PickGate.ANY) return null;
            gate = PickGate.DISTINCT_COSTS;
            text = SEARCH_EACH_WITH_A_DIFFERENT_COST.matcher(text).replaceFirst("");
        }
        // Ahead of the Element-only rider below, which is a prefix of this one — see the pattern.
        if (SEARCH_EACH_OF_A_DIFFERENT_ELEMENT_AND_COST.matcher(text).find()) {
            if (gate != PickGate.ANY) return null;
            gate = PickGate.DISTINCT_ELEMENTS_AND_COSTS;
            text = SEARCH_EACH_OF_A_DIFFERENT_ELEMENT_AND_COST.matcher(text).replaceFirst("");
        }
        if (SEARCH_EACH_OF_A_DIFFERENT_ELEMENT.matcher(text).find()) {
            // A name rider and an element rider on one search have no combined gate, so the second
            // one declines rather than replacing the first. The Element-and-cost pairing does have
            // one and is read above.
            if (gate != PickGate.ANY) return null;
            gate = PickGate.DISTINCT_ELEMENTS;
            text = SEARCH_EACH_OF_A_DIFFERENT_ELEMENT.matcher(text).replaceFirst("");
        }
        // Lifted off for the same reason as the two riders above: the phrase sits where
        // SEARCH_DECK_PATTERN expects the destination clause, so the whole search failed to parse
        // rather than parsing without the cap.
        int maxTotalCost = -1;
        Matcher totalCost = SEARCH_WITH_TOTAL_COST.matcher(text);
        if (totalCost.find()) {
            maxTotalCost = Integer.parseInt(totalCost.group("totalcost"));
            text = text.substring(0, totalCost.start()) + text.substring(totalCost.end());
        }
        // "Forward of cost 1 or Monster of cost 1" → "Forward or Monster of cost 1", so the type
        // union and the cost clause each land where SEARCH_DECK_PATTERN expects them. Rewritten
        // only when the two costs agree — see the pattern.
        Matcher perTypeCost = SEARCH_REPEATED_PER_TYPE_COST.matcher(text);
        if (perTypeCost.find() && perTypeCost.group("cost1").equals(perTypeCost.group("cost2"))) {
            text = text.substring(0, perTypeCost.start())
                    + perTypeCost.group("first") + " or " + perTypeCost.group("second")
                    + " of cost " + perTypeCost.group("cost1")
                    + text.substring(perTypeCost.end());
        }
        // Lifted off for a different reason: this one has to be in force before the cards it
        // silences reach the field, and the trailing-clause chain runs after the search.
        boolean suppressAutoAbilities = false;
        Matcher silent = AUTO_ABILITIES_WILL_NOT_TRIGGER.matcher(text);
        if (silent.find() && silent.end() == text.length()) {
            suppressAutoAbilities = true;
            text = text.substring(0, silent.start()).trim();
        }
        Matcher m = SEARCH_DECK_PATTERN.matcher(text);
        if (!m.find()) return null;

        // --- Card name filter ---
        String cardNameFilter = null;
        // Jobs named inside an identity list that also names cards, carried to the job filter below
        // — "Card Name Chloe, Job Chocobo or Card Name Chocobo" (Billy 29-048C).
        String listJobFilter = null;
        // "Card Name X with Job Y" — the one identity phrase meaning both at once rather than
        // either, so the search is told to require them together instead of taking its usual
        // reading of two filled identity filters.
        boolean identityConjunctive = m.group("cnamewithjob") != null;
        String withJobName = m.group("cnamewithjob");
        String bracketName = m.group("bracketname");
        if (withJobName != null) {
            cardNameFilter = withJobName.trim();
        } else if (bracketName != null) {
            Matcher nm = CARD_NAME_BRACKET_PATTERN.matcher(bracketName);
            if (nm.find()) cardNameFilter = nm.group(1).trim();
        } else {
            String writtenNames = m.group("cardnames");
            if (writtenNames != null) {
                String[] split = splitCardNameAndJobList(writtenNames);
                cardNameFilter = split[0];
                listJobFilter  = split[1];
            } else {
                String written = m.group("cardname");
                if (written != null) cardNameFilter = written.trim();
            }
        }

        // --- Job filter ---
        String jobFilter = null;
        String bracketJob = m.group("bracketjob");
        if (identityConjunctive) {
            jobFilter = m.group("jobwithcname").trim();
        } else if (bracketJob != null) {
            Matcher jm = JOB_BRACKET_PATTERN.matcher(bracketJob);
            if (jm.find()) jobFilter = jm.group(1).trim();
        } else {
            String writtenJob = m.group("jobnm");
            if (writtenJob != null) {
                // "Chocobo or Job Moogle or Job Ninja" → "Chocobo|Moogle|Ninja", and the comma of
                // "King, Job Prince or Job Princess" (13-093H Sara) joins as the "or" does.
                String[] parts = writtenJob.trim().split("(?i)(?:\\s*,\\s*(?:or\\s+)?|\\s+or\\s+)Job\\s+");
                jobFilter = String.join("|", parts);
            } else {
                jobFilter = listJobFilter;
            }
        }

        // --- "Job X or Card Name Y" — sets both filters; OR logic applied at match time ---
        String jobnmOr = m.group("jobnmor");
        if (jobnmOr != null) {
            jobFilter = jobnmOr.trim();
            String cnameOr = m.group("cnameor");
            if (cnameOr != null) cardNameFilter = splitCardNameList(cnameOr);
        }

        // --- "Card Name X [, Card Name Y] or Job Z" — sets both filters; OR logic at match time ---
        String cnameJobnmOr = m.group("cnamejobnmor");
        if (cnameJobnmOr != null) {
            cardNameFilter = splitCardNameList(cnameJobnmOr);
            String jobNmCnameOr = m.group("jobnmcnameor");
            if (jobNmCnameOr != null) jobFilter = jobNmCnameOr.trim();
        }

        // --- Category filter ---
        String categoryFilter = m.group("category") != null ? m.group("category").trim() : null;
        String catAfterJob = m.group("catafterjob");
        if (catAfterJob != null && categoryFilter == null) categoryFilter = catAfterJob.trim();

        // --- "Category X or Job Y" — sets both filters; OR logic applied at match time ---
        String catJobOr = m.group("catjobor");
        if (catJobOr != null) {
            categoryFilter = catJobOr.trim();
            String jobCatOr = m.group("jobcator");
            if (jobCatOr != null) jobFilter = jobCatOr.trim();
        }

        // --- Element filter (e.g. "Fire or Earth" → "Fire|Earth") ---
        // preelems captures elements that precede a Job/Name filter (e.g. "Fire Job Knight");
        // elements captures elements that follow the filter (classic ordering).
        String preElemsRaw = m.group("preelems");
        String postElemsRaw = m.group("elements");
        String elementsRaw = preElemsRaw != null ? preElemsRaw : postElemsRaw;
        String elementFilter = elementsRaw != null
                ? elementsRaw.trim().replaceAll("(?i)\\s+or\\s+", "|") : null;

        // --- Exclude name (other than Card Name X) — stated either side of the cost clause ---
        String excludeNameRaw = m.group("excludename") != null
                ? m.group("excludename") : m.group("excludename2");
        String excludeName = excludeNameRaw != null ? excludeNameRaw.trim() : null;

        // --- Exclude element (other than Light or Dark) ---
        String excludeElemRaw = m.group("excludeelem");
        String excludeElem = excludeElemRaw != null ? excludeElemRaw.trim() : null;

        // --- Type flags ---
        String  targets  = m.group("targets");
        boolean anyType  = targets == null || targets.toLowerCase().startsWith("card");
        String  tgtLower;
        if (anyType || targets == null) { tgtLower = ""; }
        else                            { tgtLower = targets.toLowerCase(); }
        boolean inclForwards = anyType || tgtLower.contains("forward") || tgtLower.contains("character");
        boolean inclBackups  = anyType || tgtLower.contains("backup")  || tgtLower.contains("character");
        boolean inclMonsters = anyType || tgtLower.contains("monster") || tgtLower.contains("character");
        boolean inclSummons  = anyType || tgtLower.contains("summon");

        // --- Type exclusion (e.g. "card other than a Backup") ---
        String excludeTypeRaw = m.group("excludetype");
        if (excludeTypeRaw != null) {
            String etl = excludeTypeRaw.toLowerCase();
            if (etl.equals("forward")   || etl.equals("character")) inclForwards = false;
            if (etl.equals("backup")    || etl.equals("character")) inclBackups  = false;
            if (etl.equals("monster")   || etl.equals("character")) inclMonsters = false;
            if (etl.equals("summon"))                                inclSummons  = false;
        }

        // --- Cost filter ---
        String costStr = m.group("cost");
        // "of cost X" reads the 《X》 this ability was paid with. Exact by default — 25-051L Rem
        // fetches a Cadet costing exactly what was paid — but "of cost X or less" is printed too
        // (5-041R Lightning, 22-049H Bartz), and carries its own comparator.
        boolean costIsX = m.group("costx") != null;
        int    costVal = costIsX ? xValue
                       : costStr == null ? -1 : Integer.parseInt(costStr);
        String costCmpRaw = costIsX ? m.group("costxcmp") : m.group("costcmp");
        // "of cost 5 or 6" — numeric second value → encode as "or_6" for meetsCostConstraint
        String costCmp = (costCmpRaw != null && costCmpRaw.matches("\\d+"))
                ? "or_" + costCmpRaw : costCmpRaw;

        // --- Power filter ("of power 5000 or less", 29-005L Cloud) ---
        String powerStr = m.group("power");
        int    powerVal = powerStr == null ? -1 : Integer.parseInt(powerStr);
        String powerCmp = m.group("powercmp");

        // --- Count ---
        String countStr = m.group("count");
        int count = (countStr != null) ? Integer.parseInt(countStr) : 1;

        // --- Destination ---
        String destText   = m.group("destination").toLowerCase();
        boolean entersDull = destText.contains("dull");
        String destination = destText.contains("hand") && destText.contains("field") ? "handOrField"
                           : destText.contains("hand")     ? "hand"
                           : destText.contains("field")    ? "field"
                           : destText.contains("break")    ? "breakZone"
                           : destText.contains("on top")   ? "deckTop"
                           :                                 "underTop";

        // --- Keyword filter ("1 card with Warp", "1 Forward with Brave") ---
        String traitWord = m.group("withtrait");
        CardData.Trait requireTrait = traitWord == null ? null
                : CardData.Trait.valueOf(traitWord.trim().replaceAll("\\s+", "_").toUpperCase(Locale.ROOT));

        // Build log label
        StringBuilder filterDesc = new StringBuilder();
        if (cardNameFilter  != null) filterDesc.append(" [Name ").append(cardNameFilter).append("]");
        if (jobFilter       != null) filterDesc.append(" [Job ").append(jobFilter).append("]");
        if (categoryFilter  != null) filterDesc.append(" [Cat ").append(categoryFilter).append("]");
        if (elementFilter   != null) filterDesc.append(" [").append(elementsRaw).append("]");
        if (excludeName     != null) filterDesc.append(" [not ").append(excludeName).append("]");
        if (excludeElem     != null) filterDesc.append(" [not ").append(excludeElem).append("]");
        if (requireTrait != null)     filterDesc.append(" [with ").append(requireTrait.displayName()).append("]");
        String typeDesc  = (targets != null && !anyType) ? " " + targets : "";
        String costLabel = CardFilters.formatCostFilterLabel(costVal, costCmp)
                + (powerVal >= 0 ? " of power " + powerVal
                        + (powerCmp != null ? " or " + powerCmp : "") : "");

        // Secondary effect: text following this search clause (e.g. ". Gain 《C》.")
        String afterSearch = text.substring(m.end()).trim().replaceAll("^[.!,]+\\s*", "").trim();
        Matcher ifFound = SEARCH_FOLLOWUP_IF_FOUND_NAMED_ALSO.matcher(afterSearch);
        String ifFoundName = null;
        Consumer<GameContext> secondary;
        if (ifFound.matches()) {
            // Only the plain search reports what it moved; a rider search would run without the check.
            if (gate != PickGate.ANY || suppressAutoAbilities || maxTotalCost >= 0
                    || powerVal >= 0 || identityConjunctive) return null;
            secondary = parse(ifFound.group("effect"), source, xValue);
            if (secondary == null) return null;
            ifFoundName = ifFound.group("name").trim();
        } else {
            secondary = afterSearch.isEmpty() ? null : parse(afterSearch, source, xValue);
        }
        final String fIfFoundName = ifFoundName;

        final String fName = cardNameFilter, fJob = jobFilter, fCat = categoryFilter;
        final String fElem = elementFilter, fExclude = excludeName, fExclElem = excludeElem;
        final boolean fwd = inclForwards, bk = inclBackups, mn = inclMonsters, sm = inclSummons;
        final int fCount = count;
        final boolean fDull = entersDull;
        final CardData.Trait fTrait = requireTrait;
        final boolean fBoth = identityConjunctive;
        // "1 Job Standard Unit Category FFCC Forward" (11-058H Bel Dat) wants the one card that is
        // both; "Category X or Job Y" sets the same two filters and wants either.
        final boolean fJobInCategory = catAfterJob != null && jobFilter != null;
        final PickGate fGate = gate;
        // "Search for 2 … with different names / each of a different Element" finds that many or
        // none — Lucio 24-111H's FAQ, Snow 12-033R's printed "(Snow cannot search for 1 card)".
        // "Up to N" takes what it can, as 1-135L Golbez and 22-067L Nacht do.
        final boolean fExact = gate != PickGate.ANY && m.group("upto") == null;
        final boolean fSilent = suppressAutoAbilities;
        final int fTotalCost = maxTotalCost;
        final int fCost = costVal;
        final String fCostCmp = costCmp;
        final int fPower = powerVal;
        final String fPowerCmp = powerCmp;
        Consumer<GameContext> search = ctx -> {
            ctx.logEntry("Effect: Search deck for " + fCount + filterDesc + typeDesc + costLabel
                    + (fBoth ? " [name and job together]" : "")
                    + (fGate != PickGate.ANY ? " [" + fGate.hint().replaceAll("^,\\s*", "") + "]" : "")
                    + (fTotalCost >= 0 ? " [total cost " + fTotalCost + " or less]" : "")
                    + (fSilent ? " [no auto-abilities]" : "")
                    + " → " + destination + (fDull ? " dull" : ""));
            if (fIfFoundName != null) {
                List<CardData> found = ctx.searchDeckForCardCollecting(fwd, bk, mn, sm, fCost, fCostCmp,
                        fName, fJob, fCat, fElem, fExclude, fExclElem, destination, fCount, fDull, fTrait);
                if (found.stream().anyMatch(c -> CardFilters.meetsCardNameFilter(c, fIfFoundName))) {
                    ctx.logEntry("Effect: found a Card Name " + fIfFoundName + " — also");
                    secondary.accept(ctx);
                }
                return;
            }
            if (fGate != PickGate.ANY || fSilent || fTotalCost >= 0) {
                ctx.searchDeckForCardWithRiders(fwd, bk, mn, sm, fCost, fCostCmp, fName, fJob,
                        fCat, fElem, fExclude, fExclElem, destination, fCount, fDull, fTrait,
                        fGate, fSilent, fTotalCost, fExact);
            } else if (fPower >= 0) {
                ctx.searchDeckForCardWithPower(fwd, bk, mn, sm, fCost, fCostCmp, fPower, fPowerCmp,
                        fName, fJob, fCat, fElem, fExclude, fExclElem, destination, fCount, fDull, fTrait);
            } else if (fJobInCategory) {
                ctx.searchDeckForJobInCategory(fwd, bk, mn, sm, fCost, fCostCmp, fJob, fCat,
                        fElem, fExclude, fExclElem, destination, fCount, fDull, fTrait);
            } else if (fBoth) {
                ctx.searchDeckForNamedCardWithJob(fwd, bk, mn, sm, fCost, fCostCmp, fName, fJob,
                        fElem, fExclude, fExclElem, destination, fCount, fDull, fTrait);
            } else {
                ctx.searchDeckForCard(fwd, bk, mn, sm, fCost, fCostCmp, fName, fJob, fCat, fElem, fExclude, fExclElem, destination, fCount, fDull, fTrait);
            }
            if (secondary != null) secondary.accept(ctx);
        };

        // A "You may" immediately before this "Search for …" makes the search optional.
        //
        // The prompt must come before the search runs, not after: searching is a public event
        // that opponents' abilities react to (5-130R Tonberry, 13-034H Remedi, 25-111H The
        // Emperor all punish a search), so a player who declines has to not have searched at
        // all. Declining also fizzles the effect, suppressing any "If you do so" payoff.
        //
        // Anchored to the text right before the match rather than looked for anywhere in the
        // ability: a "you may" attached to some other clause must not make this search optional.
        if (!YOU_MAY_IMMEDIATELY_BEFORE.matcher(text.substring(0, m.start())).find()) return search;
        return ctx -> {
            if (!ctx.promptYouMay(MAY_SEARCH_PROMPT)) {
                ctx.logEntry("Declined to search — no search takes place");
                ctx.markEffectFizzled();
                return;
            }
            search.accept(ctx);
        };
    }

    /**
     * Parses "Search for 1 Card Name X and remove it from the game. [If|When] you do so,
     * <effect>." - 1-093H Vanille, 20-047H Jenova Dreamweaver.
     *
     * <p>The search itself is mandatory; what the "if you do so" gates on is whether it found
     * anything, since the deck may hold no copy of the named card. That distinction is why this
     * cannot be built out of the ordinary search parser plus a followup: the payoff has to see the
     * search's outcome, which only {@link GameContext#searchDeckForCard} reports.
     *
     * <p>The payoff goes back through {@code parse()} so it can be anything. Only when that comes
     * back empty is the local "return <self> onto the field" reading tried - see
     * {@link ActionResolverPatterns#RETURN_SOURCE_ONTO_FIELD} for why that wording is read here
     * rather than added to the shared play-onto-field pattern.
     *
     * <p>After "When you do so" the payoff is a delayed auto ability of its own and goes on the
     * Stack (rule 11.8.17); after "If you do so" it resolves as part of this effect.
     */
    static Consumer<GameContext> tryParseSearchNamedRfgThenIfDoSo(String text, CardData source) {
        Matcher m = SEARCH_NAMED_RFG_THEN_IF_DO_SO.matcher(text.trim());
        if (!m.matches()) return null;
        String searchName = m.group("name").trim();
        String effectText = m.group("effect").trim();
        boolean toBz = m.group("bz") != null;

        Consumer<GameContext> payoff = parse(effectText, source);
        if (payoff == null) payoff = tryParseReturnSourceOntoField(effectText, source);
        if (payoff == null) payoff = tryParsePlaySourceFromBzAtEndOfTurn(effectText, source);
        if (payoff == null) return null;

        final Consumer<GameContext> resolvedPayoff = afterPaying(m.group("when") != null, source, effectText, 0, payoff);
        return ctx -> {
            ctx.logEntry("Effect: Search 1 Card Name " + searchName + " -> "
                    + (toBz ? "Break Zone" : "Removed From Game"));
            // Every filter left open but the name: the named card may be of any type.
            boolean found = ctx.searchDeckForCard(false, false, false, false,
                    -1, null, searchName, null, null, null, null, null,
                    toBz ? "breakZone" : "removedFromGame", 1, false, null);
            if (found) {
                resolvedPayoff.accept(ctx);
            } else {
                ctx.logEntry("Effect: no " + searchName + " found - \"if you do so\" skipped");
            }
        };
    }

    /**
     * Parses "Search for up to N Card Name X and remove them from the game. Then, draw M card(s) and
     * place K [Name] Counter(s) on [Self], for each card you removed due to this ability." — 17-130L
     * The Emperor. The payoff is paid once per card the search took, so a search that finds nothing
     * draws nothing and places nothing. Any counter target but the source declines.
     */
    static Consumer<GameContext> tryParseSearchNamedRfgThenDrawAndCounterPerCard(String text, CardData source) {
        Matcher m = SEARCH_NAMED_RFG_THEN_DRAW_AND_COUNTER_PER_CARD.matcher(text.trim());
        if (!m.matches() || !namesThisCard(m.group("oncard").trim(), source)) return null;
        int upTo          = Integer.parseInt(m.group("count"));
        String searchName = m.group("name").trim();
        int draw          = Integer.parseInt(m.group("draw"));
        int amount        = Integer.parseInt(m.group("amount"));
        String counter    = m.group("counter").trim();
        return ctx -> {
            ctx.logEntry("Effect: Search up to " + upTo + " Card Name " + searchName + " -> Removed From Game");
            int removed = ctx.searchDeckForCardCollecting(false, false, false, false,
                    -1, null, searchName, null, null, null, null, null,
                    "removedFromGame", upTo, false, null).size();
            if (removed == 0) {
                ctx.logEntry("Effect: no card removed — nothing drawn, no " + counter + " Counter placed");
                return;
            }
            ctx.drawCards(draw * removed);
            ctx.placeCounters(source, counter, amount * removed);
        };
    }

    /**
     * "Return [source] (onto|to) the field [dull]" — plays the source back out of its Break Zone.
     *
     * <p>Vanille 1-093H's payoff, and now a top-level parse of its own: Calbrena 5-079H grants
     * herself the same sentence as a leaves-field trigger, where it arrives as a whole effect text
     * with no search in front of it. Reached from {@code parse()} as well as from the search
     * parser, so the one reading serves both.
     *
     * <p>Self-named and checked by equality. No corpus wording returns some other card this way,
     * and one that did would mean a card this reader cannot find.
     */
    static Consumer<GameContext> tryParseReturnSourceOntoField(String text, CardData source) {
        if (source == null || source.name() == null) return null;
        Matcher m = RETURN_SOURCE_ONTO_FIELD.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        if (!name.equalsIgnoreCase(source.name())) return null;
        boolean dull = m.group("dull") != null;
        return ctx -> {
            ctx.logEntry("Effect: Return " + name + " from Break Zone -> field" + (dull ? " dull" : ""));
            // By identity. Vanille's search payoff used the by-name sweep, which returned every
            // copy in the Break Zone; both printings mean the one card the sentence is about.
            ctx.returnSourceFromBreakZoneToField(source, dull);
        };
    }

    /**
     * "Play [Self] from your Break Zone onto the field [dull] at the end of the turn." — 12-029L
     * The Emperor's search payoff. Queued for the end of the turn and returned by identity, so of
     * the two Emperors in the Break Zone by then it is the one that died, not both. A no-op if it
     * has left the Break Zone in the meantime.
     */
    static Consumer<GameContext> tryParsePlaySourceFromBzAtEndOfTurn(String text, CardData source) {
        if (source == null || source.name() == null) return null;
        Matcher m = PLAY_SOURCE_FROM_BZ_AT_END_OF_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        if (!name.equalsIgnoreCase(source.name())) return null;
        boolean dull = m.group("dull") != null;
        return ctx -> {
            ctx.logEntry("Effect: " + name + " returns from the Break Zone at the end of the turn"
                    + (dull ? " (dull)" : ""));
            ctx.addEndOfTurnEffect(later -> later.returnSourceFromBreakZoneToField(source, dull));
        };
    }

    /**
     * Parses G'raha Tia 27-044L's tiered reveal: "reveal the top N cards of your deck. Return them
     * to the bottom of your deck in any order. If there were A or more different Elements among the
     * revealed cards, &lt;first&gt;. If there were B or more, also &lt;second&gt;. If there were C or
     * more, also &lt;third&gt;."
     *
     * <p>Each tier's effect goes back through {@code parse()}, so this adds no understanding of what
     * they do — his are the ordinary draw, cost-reduction and board-sweep parsers. What it adds is
     * the number they are all thresholds on, which only the reveal knows.
     *
     * <p><b>Every stated tier must parse or none of it is claimed.</b> That is the whole reason this
     * exists: with no reader for the compound, {@code parse()} did not decline it — the parsers below
     * match with {@code find()}, so one claimed a tier out of the middle and ran it with no threshold
     * in front of it, handing out a 4 CP discount on any reveal at all. A tier this cannot read is a
     * tier that would be silently skipped or silently always run, and neither is worth having over
     * leaving the ability honestly unread.
     *
     * <p>The tiers are judged independently rather than as a ladder. They are printed ascending and
     * cumulative — "also" — so meeting the top one pays out all three, but nothing here assumes the
     * order, since a printing that broke it would otherwise silently lose a tier.
     */
    static Consumer<GameContext> tryParseRevealTopNTieredByDistinctElements(
            String text, CardData source, int xValue) {
        Matcher m = REVEAL_TOP_N_TIERED_BY_DISTINCT_ELEMENTS.matcher(text.trim());
        if (!m.matches()) return null;
        int reveal = Integer.parseInt(m.group("reveal"));

        List<Integer>               thresholds = new ArrayList<>();
        List<Consumer<GameContext>> effects    = new ArrayList<>();
        List<String>                labels     = new ArrayList<>();
        for (String[] tier : new String[][] {
                { m.group("t1"), m.group("e1") },
                { m.group("t2"), m.group("e2") },
                { m.group("t3"), m.group("e3") } }) {
            if (tier[0] == null) continue;
            String label = tier[1].trim();
            Consumer<GameContext> fn = parse(label, source, xValue);
            if (fn == null) return null;
            thresholds.add(Integer.parseInt(tier[0]));
            effects.add(fn);
            labels.add(label);
        }
        if (thresholds.isEmpty()) return null;

        return ctx -> {
            int seen = ctx.revealTopNCountDistinctElementsPlaceAllAtBottom(reveal);
            ctx.logEntry("Effect: " + seen + " different Element(s) among the revealed cards");
            for (int i = 0; i < thresholds.size(); i++) {
                if (seen < thresholds.get(i)) continue;
                ctx.logEntry("Effect: " + thresholds.get(i) + "+ Elements — " + labels.get(i));
                effects.get(i).accept(ctx);
            }
        };
    }

    /**
     * "Play [source] from your Break Zone onto your opponent's field." — Kain 13-073H's payoff for
     * dying with a Brainwashing Counter on him.
     *
     * <p>The far-side sibling of {@link #tryParseReturnSourceOntoField}, read the same way: the
     * name is checked against the carrier, and the move is by identity, so the copy the sentence is
     * about is the one that goes and a twin already in the Break Zone stays.
     */
    static Consumer<GameContext> tryParsePlaySourceFromBzOntoOppField(String text, CardData source) {
        if (source == null || source.name() == null) return null;
        Matcher m = PLAY_SOURCE_FROM_BZ_ONTO_OPP_FIELD.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry("Effect: Play " + source.name() + " from Break Zone -> opponent's field");
            ctx.playSourceFromBreakZoneOntoOpponentField(source);
        };
    }
}
