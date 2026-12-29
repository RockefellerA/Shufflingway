package shufflingway;

import static shufflingway.ActionResolverPatterns.*;

import static shufflingway.ActionResolver.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;

/**
 * Play parsers split out of {@link ActionResolver}.
 *
 * <p>Bodies only: {@code ActionResolver} keeps every dispatch chain and calls these
 * through a wildcard static import, so call order -- which is load-bearing, because
 * matchers use {@code find()} -- is unchanged.
 */
final class ActionResolverPlay {

	private ActionResolverPlay() {}

    /**
     * Parses Xande 10-008L's "choose up to 1 Fire Forward of cost 1 and up to 1 Fire Forward of
     * cost 3 in your Break Zone. Play them onto the field."
     *
     * <p>Two prompts, one per cost, both answered before anything is played. Playing between them
     * would be wrong twice over: a {@link ForwardTarget} is a position and the Break Zone closes up
     * behind a card that leaves it, so the second prompt would be reading stale indices — and the
     * card just played would be gone from the pool the player is choosing the second from, which is
     * true but only by accident of ordering.
     *
     * <p>The two picks cannot collide anyway, since a card cannot cost both 1 and 3, so neither
     * selection has to exclude the other's.
     */
    /**
     * Parses "select 1 Card Name X in your Break Zone and play it onto the field." — 14-101R
     * Ultros, whose whole ability is to mill five cards and then bring back another copy of
     * himself out of whatever landed there.
     *
     * <p>The selection is by card name across all three rows, since a name can be printed on any
     * card type and the sentence names none. Picks are played highest index first, as the Break
     * Zone compacts behind each one.
     */
    static Consumer<GameContext> tryParseSelectNamedFromBzPlay(String text) {
        Matcher m = SELECT_NAMED_FROM_BZ_PLAY.matcher(text.trim());
        if (!m.matches()) return null;
        int    count = Integer.parseInt(m.group("count"));
        String name  = m.group("name").trim();
        return ctx -> {
            ctx.logEntry("Effect: Select " + count + " " + name
                    + " in your Break Zone — play onto the field");
            selectTargets(ctx, count, false, false, false, null, null, "your Break Zone", false, false,
                    -1, null, -1, null, true, true, true, null, name, null, null, false, null, false)
                    .stream()
                    .sorted(Comparator.comparingInt(ForwardTarget::idx).reversed())
                    .forEach(ctx::playTargetOntoField);
        };
    }

    static Consumer<GameContext> tryParseChooseTwoCostsFromBzPlayBoth(String text) {
        Matcher m = CHOOSE_TWO_COSTS_FROM_BZ_PLAY_BOTH.matcher(text);
        if (!m.find()) return null;
        int    count1 = Integer.parseInt(m.group("count1"));
        int    count2 = Integer.parseInt(m.group("count2"));
        int    cost1  = Integer.parseInt(m.group("cost1"));
        int    cost2  = Integer.parseInt(m.group("cost2"));
        String elem1  = m.group("elem1");
        String elem2  = m.group("elem2");
        String type1  = m.group("type1").toLowerCase(java.util.Locale.ROOT);
        String type2  = m.group("type2").toLowerCase(java.util.Locale.ROOT);
        return ctx -> {
            ctx.logEntry("Effect: Choose up to " + count1 + " " + (elem1 != null ? elem1 + " " : "")
                    + m.group("type1") + " of cost " + cost1 + " and up to " + count2 + " "
                    + (elem2 != null ? elem2 + " " : "") + m.group("type2") + " of cost " + cost2
                    + " in your Break Zone — play them onto the field");
            List<ForwardTarget> picks = new ArrayList<>();
            picks.addAll(selectFromOwnBreakZone(ctx, count1, cost1, elem1, type1));
            picks.addAll(selectFromOwnBreakZone(ctx, count2, cost2, elem2, type2));
            picks.stream()
                    .sorted(Comparator.comparingInt(ForwardTarget::idx).reversed())
                    .forEach(ctx::playTargetOntoField);
        };
    }

    /** One "up to {@code count} [Element] [type] of cost {@code cost}" pick from the caster's Break Zone. */
    private static List<ForwardTarget> selectFromOwnBreakZone(GameContext ctx, int count, int cost,
            String element, String typeLower) {
        return selectTargets(ctx, count, true, false, false, null, element, "your Break Zone", false, false,
                cost, null, -1, null,
                typeLower.startsWith("forward") || typeLower.startsWith("character"),
                typeLower.startsWith("backup")  || typeLower.startsWith("character"),
                typeLower.startsWith("monster") || typeLower.startsWith("character"),
                null, null, null, null, false, null, false);
    }

    static Consumer<GameContext> tryParseChooseWarpCardRemoveCounter(String text) {
        if (!CHOOSE_WARP_CARD_REMOVE_COUNTER.matcher(text).find()) return null;
        return GameContext::chooseAndRemoveWarpCounter;
    }
    static Consumer<GameContext> tryParseChooseWarpCardMayRemoveCounter(String text) {
        if (!CHOOSE_WARP_CARD_MAY_REMOVE_COUNTER.matcher(text).find()) return null;
        return GameContext::chooseAndMayRemoveWarpCounter;
    }
    static Consumer<GameContext> tryParseDoublePlayerAbilityOutgoingThisTurn(String text) {
        if (!DOUBLE_PLAYER_ABILITY_OUTGOING_THIS_TURN.matcher(text).find()) return null;
        return ctx -> ctx.doublePlayerAbilityOutgoingDamage();
    }
    /**
     * Parses Doublecast (Yuna): "When you cast a Summon this turn, you may cast 1 Summon from
     * your hand with a cost inferior to that of the Summon you cast without paying its cost."
     */
    static Consumer<GameContext> tryParseDoublecastFreeSummons(String text) {
        if (!DOUBLECAST_FREE_SUMMONS_PATTERN.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Doublecast — after each Summon cast this turn, "
                + "lower-cost hand Summons cast free");
            ctx.activateDoublecastFreeSummons();
        };
    }
    static Consumer<GameContext> tryParseIfCastAtLeast(String text, CardData source, int xValue) {
        Matcher m = IF_CAST_AT_LEAST.matcher(text.trim());
        if (!m.matches()) return null;
        int min = Integer.parseInt(m.group("min"));
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            int cast = ctx.selfCardsCastThisTurn();
            if (cast >= min) {
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: only cast " + cast + " card(s) this turn (need " + min + ") — skipped");
            }
        };
    }
    /**
     * Parses "At the end of your opponent's turn, play [CardName] onto the field." — schedules
     * {@link GameContext#playNamedFromRfpOntoField} to fire at the end of the opponent's next turn.
     *
     * <p>When the name is the source's own (26-025C and 11-140S Kadaj, which removed themselves the
     * turn before), it is that card that comes back, by identity: by name another copy in the
     * removed-from-game zone would do, and so would this one after leaving that zone and returning
     * to it as a new card.
     */
    static Consumer<GameContext> tryParseEndOfOppTurnPlayNamedOntoField(String text, CardData source) {
        Matcher m = AT_END_OF_OPP_TURN_PLAY_NAMED_ONTO_FIELD.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        if (source != null && name.equalsIgnoreCase(source.name()))
            return ctx -> ctx.addEndOfOpponentTurnEffect(later -> later.playSourceFromRfpOntoField(source));
        return ctx -> ctx.addEndOfOpponentTurnEffect(ctx2 -> ctx2.playNamedFromRfpOntoField(name));
    }
    /**
     * Parses "Play [CardName] onto the field at the end of the turn." — the delayed half of
     * Lightning 16-124H's Switch Schemata, whose preceding sentence removed the card from the
     * game, and of Ardyn B-024's put-into-the-Break-Zone trigger. The wording names no zone, so
     * this queues {@link GameContext#playNamedFromHoldingZoneOntoField} for the current turn's
     * end phase and lets it find the card wherever the ability's earlier half left it.
     */
    static Consumer<GameContext> tryParseEndOfTurnPlayNamedOntoField(String text, CardData source) {
        Matcher m = PLAY_NAMED_ONTO_FIELD_AT_END_OF_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        // "it"/"them" points at a card chosen earlier in the same ability (Kytes 15-047R,
        // Ghost (VII) 20-046C, Cactuar Conductor 26-049R), not at a name the RFG lookup could
        // find. That form is the choose chain's followup, and must be left to it.
        if (name.equalsIgnoreCase("it") || name.equalsIgnoreCase("them")) return null;
        // Every named printing is the card itself (11-065H / B-024 Ardyn, 12-024H Emet-Selch,
        // 16-124H Lightning, 21-117R Rhus, 28-081L Kain), so it comes back by identity from
        // wherever the ability left it. By name, any copy — or the opponent's — would do.
        if (source != null && name.equalsIgnoreCase(source.name())) {
            return ctx -> {
                ctx.logEntry("Effect: Play " + name + " onto the field at the end of the turn");
                ctx.addEndOfTurnEffect(later -> {
                    later.playSourceFromRfpOntoField(source);
                    later.returnSourceFromBreakZoneToField(source, false);
                });
            };
        }
        return ctx -> {
            ctx.logEntry("Effect: Play " + name + " onto the field at the end of the turn");
            ctx.addEndOfTurnEffect(ctx2 -> ctx2.playNamedFromHoldingZoneOntoField(name));
        };
    }
    /**
     * Parses "Remove [Self] from the game. Then, play [Self] onto the field [dull]." — Lightning
     * 4-115L's immediate self-blink. The card leaves for the RFG zone and comes straight back, so
     * the replay is {@link GameContext#playSourceFromRfpOntoField(CardData, boolean)} on the source
     * itself, rather than the Break-Zone route the second sentence would take alone.
     */
    static Consumer<GameContext> tryParseRemoveSelfThenPlaySelfOntoField(String text, CardData source) {
        if (source == null) return null;
        Matcher m = REMOVE_SELF_THEN_PLAY_SELF_ONTO_FIELD.matcher(text.trim());
        if (!m.matches()) return null;
        // Both halves must name the source: "Remove X from the game. Play Y onto the field" is a
        // different effect, and the RFG-top lookup below would return the wrong card for it.
        String name = m.group("name").trim();
        if (!name.equalsIgnoreCase(source.name())) return null;
        if (!m.group("name2").trim().equalsIgnoreCase(source.name())) return null;
        boolean dull = m.group("dull") != null;
        // Ghis's ", then remove the top 3 cards of your deck from the game" — both halves or neither.
        String restText = m.group("rest");
        Consumer<GameContext> rest = restText == null ? null : parse(restText.trim() + ".", source);
        if (restText != null && rest == null) return null;
        if (m.group("ifDoSo") != null)
            return ctx -> {
                if (!removeSourceStillOnField(ctx, source)) return;
                ctx.playSourceFromRfpOntoField(source, dull);
                if (rest != null) rest.accept(ctx);
            };
        return ctx -> {
            if (removeSourceStillOnField(ctx, source)) ctx.playSourceFromRfpOntoField(source, dull);
            if (rest != null) rest.accept(ctx);
        };
    }

    /**
     * The "remove [Self] from the game" of a blink, or of an effect that takes its own card along
     * with what it chose (28-030H Shuyin), done only while the source is still on the field — and
     * whether it was. A card that has left the field since the ability triggered is a new object
     * its ability cannot reach: 9-106R Ghis, broken by the damage that triggered him, stays in the
     * Break Zone, and nothing after "If you do so" happens. Not for a "when put from the field into
     * the Break Zone" trigger, whose card is in the Break Zone from the start:
     * {@link GameContext#removeSourceCardFromGame} looks there too.
     */
    static boolean removeSourceStillOnField(GameContext ctx, CardData source) {
        if (ctx.locateOnField(source) == null) {
            ctx.logEntry(source.name() + " is no longer on the field — not removed");
            ctx.markEffectFizzled();
            return false;
        }
        ctx.logEntry("Effect: Remove " + source.name() + " from the game");
        ctx.removeSourceCardFromGame(source);
        return true;
    }
    static Consumer<GameContext> tryParseIfEitherPlayerNoForwardsPutSourceToBz(String text, CardData source) {
        if (source == null) return null;
        Matcher m = IF_EITHER_PLAYER_NO_FORWARDS_PUT_SOURCE_TO_BZ.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            if (!aPlayerControlsNoForwards(ctx)) return;
            ctx.logEntry("Effect: a player controls no Forwards — put " + source.name() + " into the Break Zone");
            ctx.putSourceIntoBreakZone(source);
        };
    }
    static boolean aPlayerControlsNoForwards(GameContext ctx) {
        return ctx.selfForwardCount() == 0 || ctx.opponentForwardCount() == 0;
    }
    /** No-op recogniser for multi-play grant field abilities handled as static card properties. */
    static Consumer<GameContext> tryParseMultiPlayGrant(String text) {
        if (CardData.MULTI_LIGHT_DARK_PLAY_PATTERN.matcher(text).matches()) return ctx -> {};
        if (CardData.MULTI_NAME_PLAY_PATTERN.matcher(text).matches())       return ctx -> {};
        return null;
    }
    /**
     * Parses "Choose 1 Summon [or ability] targeting/choosing a Character/Forward/Backup you
     * control. Cancel its effect." Only entries one of whose targets is a card of that type the
     * canceler controls are eligible.
     */
    static Consumer<GameContext> tryParseCancelSummonTargetingMyCharacter(String text) {
        Matcher m = CANCEL_SUMMON_TARGETING_MY_CHARACTER.matcher(text);
        if (!m.find()) return null;
        boolean orAbility = m.group("orability") != null;
        // "ability" here is the same union parseAbilityTypeFilter builds for the bare word: any
        // non-Summon entry that is not an EX Burst.
        Predicate<StackEntry> filter = orAbility
                ? e -> !e.isExBurstEntry()
                : StackEntry::isSummon;
        String type = m.group("type");
        String what = (orAbility ? "Summon or ability" : "Summon") + " choosing your " + type;
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 " + what + " — cancel its effect");
            Predicate<StackEntry> choosing = ctx.stackEntryChoosingOwnType(type);
            ctx.cancelFilteredAbilityOnStack(choosing == null ? filter : filter.and(choosing),
                    "Choose 1 " + what + " to cancel:", true);
        };
    }
    /**
     * Recognizes "Players cannot cast Summons." as a known passive field ability.
     * Returns a no-op consumer (the restriction is enforced statically by {@link MainWindow}).
     */
    static Consumer<GameContext> tryParsePlayerCannotCastSummons(String text) {
        if (!PLAYERS_CANNOT_CAST_SUMMONS.matcher(text.trim()).matches()) return null;
        return ctx -> ctx.logEntry("Static: Players cannot cast Summons");
    }
    /**
     * Parses "During this turn, your opponent cannot cast any cards." — Vayne 28-117H.
     *
     * <p>Unlike the field ability above, this one is an effect that fires and has to be recorded:
     * it is the payoff of a "when Vayne is put from the field into the Break Zone" trigger, so the
     * card stating it is gone by the time the prohibition applies and nothing on the field can be
     * consulted for it. The turn-scoped flag it sets is what the cast gates read.
     */
    static Consumer<GameContext> tryParseOpponentCannotCastAnyCardsThisTurn(String text) {
        if (!OPPONENT_CANNOT_CAST_ANY_CARDS_THIS_TURN.matcher(text.trim()).matches()) return null;
        return GameContext::setOpponentCannotCastThisTurn;
    }
    /**
     * Parses "During this turn, your opponent cannot cast Summons." — Sol (FFBE) 18-106H's third
     * modal action.
     *
     * <p>The narrow twin of the parser above, and turn-scoped for a different reason than either
     * neighbour. Vayne's total ban outlives the card that states it; Sol stays on the field, but
     * says this from a beginning-of-Attack-Phase trigger and only on the turns the option is
     * taken — so it is an event's aftermath, not something the field can be read for. That is what
     * separates it from 15-021R General Leo's "Players cannot cast Summons.", which is a field
     * ability and lasts exactly as long as Leo does.
     */
    static Consumer<GameContext> tryParseOpponentCannotCastSummonsThisTurn(String text) {
        if (!OPPONENT_CANNOT_CAST_SUMMONS_THIS_TURN.matcher(text.trim()).matches()) return null;
        return GameContext::setOpponentCannotCastSummonsThisTurn;
    }
    /**
     * Parses "Choose 1 [Element] Summon in your Break Zone. You can cast it at any time
     * you could normally cast it this turn. The cost required to cast it is reduced by N."
     * At resolution: shows a chooser, moves the picked Summon BZ→hand, and registers a
     * cardname-targeted CostReductionModifier so the existing hand-cast path discounts it.
     */
    static Consumer<GameContext> tryParseChooseSummonInBzCastable(String text) {
        Matcher m = CHOOSE_SUMMON_IN_BZ_CASTABLE.matcher(text);
        if (!m.find()) return null;
        final String element = m.group("element").trim();
        final int    amount  = Integer.parseInt(m.group("amount"));
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 " + element + " Summon in BZ — castable this turn (cost -" + amount + ")");
            ctx.chooseSummonInBzMakeCastable(element, amount);
        };
    }
    static Consumer<GameContext> tryParseChooseFromOppBzCastable(String text) {
        Matcher m = CHOOSE_FROM_OPP_BZ_CASTABLE.matcher(text);
        if (!m.find()) return null;
        String t = m.group("type").toLowerCase(java.util.Locale.ROOT);
        final boolean inclForwards = t.startsWith("forward") || t.startsWith("character");
        final boolean inclBackups  = t.startsWith("backup")  || t.startsWith("character");
        final boolean inclMonsters = t.startsWith("monster") || t.startsWith("character");
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 " + t + " in opponent's BZ, remove from game — castable as your own");
            ctx.chooseFromOpponentBzMakeCastable(inclForwards, inclBackups, inclMonsters);
        };
    }
    static Consumer<GameContext> tryParseChooseSummonsFromBzCastable(String text) {
        Matcher mg = CHOOSE_SUMMONS_FROM_BZ_GAME.matcher(text);
        if (mg.find()) {
            final int count = Integer.parseInt(mg.group("count"));
            final boolean eitherBz = !mg.group("scope").toLowerCase(java.util.Locale.ROOT).equals("your");
            return ctx -> {
                ctx.logEntry("Effect: Choose " + count + " Summon(s) from BZ, remove from game — castable as your own this game");
                ctx.chooseSummonsFromBzMakeCastable(count, eitherBz, false, false, false);
            };
        }
        Matcher mt = CHOOSE_SUMMONS_FROM_BZ_TURN.matcher(text);
        if (mt.find()) {
            final int count = Integer.parseInt(mt.group("count"));
            final boolean eitherBz = !mt.group("scope").toLowerCase(java.util.Locale.ROOT).equals("your");
            String rfgClause = mt.group("rfg") != null ? mt.group("rfg").toLowerCase(java.util.Locale.ROOT) : "";
            final boolean rfgAfterUse = rfgClause.contains("after use");
            return ctx -> {
                ctx.logEntry("Effect: Choose " + count + " Summon(s) from BZ — castable as your own this turn"
                        + (rfgAfterUse ? " (removed from game after use)" : ""));
                ctx.chooseSummonsFromBzMakeCastable(count, eitherBz, true, rfgAfterUse, false);
            };
        }
        // Last of the three on purpose: this one reads the printings that leave the duration
        // unsaid, so it must not be offered a text the turn-scoped branch above would have taken.
        Matcher mi = CHOOSE_SUMMONS_FROM_BZ_GAME_IMPLICIT.matcher(text.trim());
        if (mi.matches()) {
            final int count = Integer.parseInt(mi.group("count"));
            final boolean eitherBz = !mi.group("scope").toLowerCase(java.util.Locale.ROOT).equals("your");
            return ctx -> {
                ctx.logEntry("Effect: Choose " + count + " Summon(s) from BZ, remove from game — castable as your own this game");
                ctx.chooseSummonsFromBzMakeCastable(count, eitherBz, false, false, false);
            };
        }
        return null;
    }
    /**
     * Parses "Play the Forward placed in the Break Zone onto the field dull" — Lunafreya 8-132L.
     *
     * <p>The card is the one whose departure fired the trigger this effect hangs off, so it is
     * neither named nor chosen: the context resolves it from the trigger now resolving.
     */
    static Consumer<GameContext> tryParsePlayBrokenCardOntoFieldDull(String text) {
        if (!PLAY_BROKEN_CARD_ONTO_FIELD_DULL.matcher(text.trim()).matches()) return null;
        return GameContext::playTriggeringBrokenCardOntoFieldDull;
    }
    /**
     * Parses "Play it onto the field[ dull]" where "it" is the card whose trip to the Break Zone
     * fired the trigger — Bartz 15-055H's payoff, which brings back the Job Warrior of Light that
     * went, not Bartz.
     *
     * <p>Claimed only when {@code source} prints the sentence inside a "put into the Break Zone"
     * watcher whose subject is not the source itself. Everywhere else "it" is the source (a card
     * playing itself back) or a card an earlier clause searched for or chose, which is
     * {@link #tryParsePlaySourceOntoField}'s reading.
     */
    static Consumer<GameContext> tryParsePlayWatchedBrokenCardOntoField(String text, CardData source) {
        if (source == null) return null;
        String t = text.trim();
        Matcher m = PLAY_IT_ONTO_FIELD.matcher(t);
        if (!m.matches()) return null;
        boolean watchesAnother = source.autoAbilities().stream().anyMatch(aa ->
                aa.trigger().contains("break zone")
                        && !CardFilters.meetsCardNameFilter(source, aa.triggerCard().trim())
                        && aa.effectText().toLowerCase(Locale.ROOT).contains(t.toLowerCase(Locale.ROOT)));
        if (!watchesAnother) return null;
        boolean dull = m.group("dull") != null;
        return ctx -> {
            ctx.logEntry("Effect: Play the card put into the Break Zone onto the field" + (dull ? " dull" : ""));
            if (dull) ctx.playTriggeringBrokenCardOntoFieldDull();
            else ctx.playTriggeringBrokenCardOntoField();
        };
    }
    /**
     * Parses "Add it to your hand" — Gogo 24-022H. The salvage twin of the parser above, and the
     * card is resolved the same way: "it" is the one whose arrival in the Break Zone fired the
     * trigger this effect hangs off, so nothing is named and nothing is chosen.
     */
    static Consumer<GameContext> tryParseAddBrokenCardToHand(String text) {
        if (!ADD_TRIGGERING_BROKEN_CARD_TO_HAND.matcher(text.trim()).matches()) return null;
        return GameContext::addTriggeringBrokenCardToHand;
    }
    /**
     * Parses "Search for a Monster with the same name and add it to your hand" -- Mira 4-137L. The
     * third of the trigger-card parsers, and the name comes from the same place the other two get
     * their card: the event that fired the trigger this effect hangs off.
     *
     * <p>Only the name is copied off that card. The type stays the one the sentence prints, so a
     * Monster's departure still fetches a Monster and not just anything sharing its name.
     */
    static Consumer<GameContext> tryParseSearchMatchingBrokenCard(String text) {
        Matcher m = SEARCH_MATCHING_TRIGGERING_BROKEN_CARD.matcher(text.trim());
        if (!m.matches()) return null;
        String type = m.group("type").toLowerCase(Locale.ROOT);
        boolean anyType = type.equals("card");
        boolean fwd = anyType || type.equals("forward") || type.equals("character");
        boolean bkp = anyType || type.equals("backup")  || type.equals("character");
        boolean mon = anyType || type.equals("monster") || type.equals("character");
        boolean smn = anyType || type.equals("summon");
        String destination = m.group("destination").toLowerCase(Locale.ROOT).contains("hand")
                ? "hand" : "field";
        return ctx -> {
            ctx.logEntry("Effect: Search for a " + type + " with the same name -> " + destination);
            ctx.searchDeckMatchingTriggeringBrokenCardName(fwd, bkp, mon, smn, destination, 1);
        };
    }
    /**
     * Parses "Search for 1 Category [C] Character of the same card type and add it to your hand" —
     * Mira 11-122H. The fourth of the trigger-card parsers, and the mirror image of the one above:
     * there the event supplies the name and the sentence keeps its printed type, here the event
     * supplies the type and the sentence keeps its printed Category.
     *
     * <p>So a Backup leaving fetches a Backup of that Category, and a Forward a Forward — which is
     * the whole of what "the same card type" adds over the sentence's own "Character".
     */
    static Consumer<GameContext> tryParseSearchSameCardTypeAsBrokenCard(String text) {
        Matcher m = SEARCH_SAME_CARD_TYPE_AS_TRIGGERING_BROKEN_CARD.matcher(text.trim());
        if (!m.matches()) return null;
        final String category = m.group("category").trim();
        return ctx -> {
            ctx.logEntry("Effect: Search for a Category " + category
                    + " Character of the same card type as the card put into the Break Zone");
            ctx.searchDeckMatchingTriggeringBrokenCardType(category, "hand", 1);
        };
    }

    /**
     * Parses 16-067L Aerith's countdown: "if 1 or more Reraise Counters are placed on Aerith, remove
     * 1 Reraise Counter from Aerith. Then, if there are no Reraise Counters on Aerith, play Aerith
     * onto the field". She uses it from the removed-from-game zone, so the play returns that copy
     * from there, by identity.
     */
    static Consumer<GameContext> tryParseCounterCountdownThenPlaySource(String text, CardData source) {
        if (source == null) return null;
        Matcher m = COUNTER_COUNTDOWN_THEN_PLAY_SOURCE.matcher(text.trim());
        if (!m.matches()) return null;
        for (String g : new String[] { "n1", "n2", "n3", "n4" })
            if (!m.group(g).trim().equalsIgnoreCase(source.name())) return null;
        String counter = m.group("counter").trim();
        return ctx -> {
            if (ctx.getCounters(source, counter) < 1) {
                ctx.logEntry(source.name() + " has no " + counter + " Counters — nothing happens");
                return;
            }
            ctx.removeCounters(source, counter, 1);
            if (ctx.getCounters(source, counter) == 0) ctx.playSourceFromRfpOntoField(source);
        };
    }

    /**
     * Parses "&lt;effect&gt;. At the end of the turn, break [Self]." — 17-013C Berserker's price for
     * its boost. The effect must parse on its own; the break is scheduled through
     * {@link GameContext#breakSourceAtEndOfTurn}.
     */
    static Consumer<GameContext> tryParseThenBreakSelfAtEndOfTurn(String text, CardData source) {
        if (source == null) return null;
        Matcher m = THEN_BREAK_SELF_AT_END_OF_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        Consumer<GameContext> head = parse(m.group("head").trim(), source);
        if (head == null) return null;
        return ctx -> {
            head.accept(ctx);
            ctx.breakSourceAtEndOfTurn(source);
        };
    }

    /**
     * Parses "At the end of the turn, remove [Self] from the game." — 20-130L Zenos, the price of
     * casting him from the Break Zone. Queued, not done now: RemoveNamedFromGame find()s the
     * removal out of the sentence and used to remove him the moment he arrived.
     */
    static Consumer<GameContext> tryParseRemoveSelfAtEndOfTurn(String text, CardData source) {
        if (source == null) return null;
        Matcher m = REMOVE_SELF_AT_END_OF_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry("End-of-turn effect queued: remove " + source.name() + " from the game");
            ctx.addEndOfTurnEffect(later -> later.removeSourceCardFromGame(source));
        };
    }

    /**
     * Parses "Name 1 Element other than Light and Dark. Until the end of the turn, the Element of
     * [Self] becomes the named one." — 1-173C Mime. Both sentences or neither.
     */
    static Consumer<GameContext> tryParseNameElementSelfBecomesUntilEot(String text, CardData source) {
        if (source == null) return null;
        Matcher m = NAME_ELEMENT_SELF_BECOMES_UNTIL_EOT.matcher(text.trim());
        if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            // Ordered, not Set.of: that randomises iteration order per JVM run, which leaks into
            // anything that records the call.
            String element = ctx.selectElement(source.name() + " — name 1 Element other than Light and Dark",
                    new LinkedHashSet<>(List.of("Light", "Dark")));
            if (element == null) { ctx.logEntry("No Element named"); return; }
            ctx.setSourceElementUntilEndOfTurn(source, element);
        };
    }

    /**
     * Parses "Add [Self] to your hand at the end of the turn." — 12-074H Argy. Queued, and by
     * identity: ReturnNamedToHand find()s "add Argy to your hand" out of the sentence and returned
     * a card by that name at once.
     */
    static Consumer<GameContext> tryParseAddSelfToHandAtEndOfTurn(String text, CardData source) {
        if (source == null) return null;
        Matcher m = ADD_SELF_TO_HAND_AT_END_OF_TURN.matcher(text.trim());
        if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry("End-of-turn effect queued: add " + source.name() + " to your hand");
            ctx.addEndOfTurnEffect(later -> later.returnSourceFromBreakZoneToHand(source));
        };
    }

    /**
     * Parses "Play [name] onto [the] field [dull]" for break-zone-origin abilities where
     * the card name matches the source.  Does not require a "from Break Zone" qualifier —
     * BZ-origin abilities say "Play [itself] onto the field" knowing they start in the BZ.
     */
    static Consumer<GameContext> tryParsePlaySourceOntoField(String text, CardData source) {
        if (source == null) return null;
        Matcher m = PLAY_SOURCE_ONTO_FIELD_PATTERN.matcher(text);
        if (!m.find()) return null;
        String name = m.group("name").trim();
        // "it" is a self-referential pronoun (e.g. "play it onto the field" in pay-cost abilities)
        // — unless the text searched or revealed a card first, in which case "it" is that card.
        // Read as the source, 11-136S / 4-094R / 5-033R played themselves back from the Break
        // Zone instead of searching, and 14-106H Golbez / 16-020L Luso instead of revealing.
        if (name.equalsIgnoreCase("it") && SEARCHED_OR_REVEALED_CARD.matcher(text).find()) return null;
        if (name.equalsIgnoreCase("it") && IT_IS_TESTED_OR_REPLACED.matcher(text).find()) return null;
        String resolvedName = name.equalsIgnoreCase("it") ? source.name() : name;
        if (!resolvedName.equalsIgnoreCase(source.name())) return null;
        boolean dull = m.group("dull") != null;
        // An ability usable only while the card is in hand plays it from there (24-070L Lightning).
        if (CardData.WHILE_CARD_IN_HAND_PATTERN.matcher(text).find()) {
            if (dull) return null;
            return ctx -> {
                ctx.logEntry("Effect: Play " + resolvedName + " from hand → field");
                ctx.playSourceFromHandOntoField(source);
            };
        }
        // This copy, by identity. Every printing (26-122H Ardyn, 11-117R Ceodore, 17-019R Marilith …)
        // is an ability of the card in the Break Zone about itself; by name, a second copy there
        // came out too, and the unique-name rule then sent both back.
        return ctx -> {
            ctx.logEntry("Effect: Play " + resolvedName + " from Break Zone → field" + (dull ? " dull" : ""));
            ctx.returnSourceFromBreakZoneToField(source, dull);
        };
    }

    /**
     * {@link ActionResolverPatterns#PLAY_SOURCE_THEN_WHEN_IT_ENTERS}. "When Ardyn enters the field" is
     * a delayed auto ability this play sets off (rule 11.8.17): it goes on the Stack by itself once he
     * is there, and a play that put nothing onto the field triggers nothing.
     */
    static Consumer<GameContext> tryParsePlaySourceThenWhenItEnters(String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = PLAY_SOURCE_THEN_WHEN_IT_ENTERS.matcher(stripRestrictionSentences(text).trim());
        if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(source.name())
                || !m.group("name2").trim().equalsIgnoreCase(source.name())) return null;
        String innerText = m.group("inner").trim();
        Consumer<GameContext> inner = parse(innerText, source, xValue);
        // Played from the hand, it would not come out of the Break Zone.
        if (inner == null || CardData.WHILE_CARD_IN_HAND_PATTERN.matcher(text).find()) return null;
        boolean dull = m.group("dull") != null;
        return ctx -> {
            ctx.logEntry("Effect: Play " + source.name() + " from Break Zone → field" + (dull ? " dull" : ""));
            if (ctx.returnSourceFromBreakZoneToField(source, dull))
                ctx.triggerWhenYouDoSo(source, innerText, xValue, inner);
        };
    }

    /**
     * Parses "Remove [Self] from the game. At the beginning of your next Main Phase 1, play [Self]
     * onto the field." - 23-051L Hope, a self-blink that spans the turn boundary.
     *
     * <p>Read as one sentence pair, and it has to be: on its own the first half is an ordinary
     * remove-from-game, which is what claimed this text before - Hope left the game and never
     * came back.
     *
     * <p>The trailing "You can only use this ability during your turn." is stripped before
     * matching, as the other whole-text parsers do. It is a restriction carried as a flag on the
     * ability and gated at activation, not an effect to resolve here.
     */
    static Consumer<GameContext> tryParseRemoveSelfReturnNextMainPhase1(String text, CardData source) {
        if (source == null) return null;
        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;
        Matcher m = REMOVE_SELF_RETURN_NEXT_MAIN_PHASE_1.matcher(matchOn.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        if (!name.equalsIgnoreCase(source.name())) return null;
        if (!m.group("name2").trim().equalsIgnoreCase(source.name())) return null;
        // 17-056L Noel's "If you do so" and 23-051L Hope's bare sequence come to the same thing: what
        // returns is the card this removed, by identity, so a removal that found nothing returns
        // nothing. By name, another copy would do, and so would this one after something else had
        // moved it on — a new card by then (rule 7.4), which the return does not reach.
        return ctx -> {
            if (!removeSourceStillOnField(ctx, source)) return;
            ctx.logEntry("Effect: " + name + " returns at the beginning of the next Main Phase 1");
            ctx.addPendingMainPhase1Effect(later -> later.playSourceFromRfpOntoField(source));
        };
    }

    /**
     * 23-118H Ardyn: "you may play 1 face down Card Name Ardyn from your LB deck onto the field
     * dull. If you do so, turn 1 face down card in your LB deck face up."
     *
     * <p>Asks nothing. The printed "you may" is lifted into {@code AutoAbility.youMay()}, and the
     * trigger layer puts that offer once, as the ability triggers: declined, it never reaches the
     * Stack, so nothing leaves the LB deck. The pattern starts at "Play", so only that lifted text —
     * never a sentence still carrying its "you may" — reaches this reader.
     *
     * <p>The turn-up is gated on the play having happened, which is what "If you do so" says — but
     * <em>only</em> on that. It is not a cost the play is contingent on, and the official FAQ is
     * explicit: Ardyn plays from the LB deck even when no face-down card is left to turn up. So the
     * play's answer gates the turn-up and the turn-up's answer gates nothing, which is why one is
     * read and the other is not.
     */
    static Consumer<GameContext> tryParsePlayFaceDownLbCardOntoFieldDull(String text) {
        Matcher m = PLAY_FACE_DOWN_LB_CARD_ONTO_FIELD_DULL.matcher(text.trim());
        if (!m.matches()) return null;
        final String  name      = m.group("name").trim();
        final boolean turnsUp   = m.group("turnup") != null;
        return ctx -> {
            if (!ctx.playFaceDownLbCardOntoFieldDull(name)) return;
            if (turnsUp) ctx.turnOneFaceDownLbCardFaceUp();
        };
    }
}
