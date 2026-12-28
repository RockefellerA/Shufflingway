package shufflingway;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Matcher;

import static shufflingway.ActionResolver.*;
import static shufflingway.ActionResolverPatterns.*;

/**
 * Restriction parsers split out of {@link ActionResolver}.
 *
 * <p>Bodies only: {@code ActionResolver} keeps every dispatch chain and calls these
 * through a wildcard static import, so call order -- which is load-bearing, because
 * matchers use {@code find()} -- is unchanged.
 */
final class ActionResolverRestriction {

	private ActionResolverRestriction() {}

    static Consumer<GameContext> tryParseOwnForwardsCannotBeChosenByExBurst(String text) {
        if (!OWN_FORWARDS_CANNOT_BE_CHOSEN_BY_EX_BURST.matcher(text.trim()).matches()) return null;
        return ctx -> ctx.shieldOwnForwardsCannotBeChosenByExBurst();
    }
    static Consumer<GameContext> tryParseAllForwardsCannotBeChosenByExBursts(String text) {
        if (!ALL_FORWARDS_CANNOT_BE_CHOSEN_BY_EX_BURSTS.matcher(text.trim()).matches()) return null;
        return ctx -> ctx.shieldAllForwardsCannotBeChosenByExBurst();
    }
    static Consumer<GameContext> tryParseExBurstSuppression(String text) {
        if (!EX_BURST_SUPPRESSION_PATTERN.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: EX Bursts due to this ability are suppressed");
            ctx.suppressExBurstsThisAbility();
        };
    }
    static Consumer<GameContext> tryParseStandaloneGainsTraitsAndCannotBeBlocked(
            String text, CardData source) {
        if (source == null) return null;
        Matcher m = STANDALONE_GAINS_TRAITS_AND_CANNOT_BE_BLOCKED.matcher(text);
        if (!m.find()) return null;
        String subject = m.group("subject").trim();
        if (!subject.equalsIgnoreCase(source.name())) return null;
        EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        String logSuffix = boostLogSuffix(0, traits) + " and cannot be blocked until end of turn";
        return ctx -> {
            ctx.logEntry(source.name() + logSuffix);
            ctx.boostSourceForward(source, 0, traits);
            ctx.setSourceForwardCannotBeBlocked(source);
        };
    }
    static Consumer<GameContext> tryParseStandaloneGainsTraitsAndCannotBeBlockedTrailing(
            String text, CardData source) {
        if (source == null) return null;
        Matcher m = STANDALONE_GAINS_TRAITS_AND_CANNOT_BE_BLOCKED_TRAILING.matcher(text);
        if (!m.find()) return null;
        String subject = m.group("subject").trim();
        if (!subject.equalsIgnoreCase(source.name())) return null;
        EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        String logSuffix = boostLogSuffix(0, traits) + " and cannot be blocked until end of turn";
        return ctx -> {
            ctx.logEntry(source.name() + logSuffix);
            ctx.boostSourceForward(source, 0, traits);
            ctx.setSourceForwardCannotBeBlocked(source);
        };
    }
    static Consumer<GameContext> tryParseStandaloneGainsCannotBeBlocked(
            String text, CardData source) {
        if (source == null) return null;
        Matcher m = STANDALONE_GAINS_CANNOT_BE_BLOCKED.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry(source.name() + " cannot be blocked until end of turn");
            ctx.setSourceForwardCannotBeBlocked(source);
        };
    }
    /**
     * Parses standalone "cannot be broken until end of turn" grants:
     * <ul>
     *   <li>"[CardName] gains '[...] cannot be broken.' until end of turn." — self-shield</li>
     *   <li>"[CardName] gains '[...] cannot be broken by opposing Summons or abilities that
     *       don't deal damage.' until the end of the turn." — self-shield vs non-damage breaks</li>
     *   <li>"All [the] Forwards you control gain '[...] cannot be broken.' until end of turn." — all own</li>
     *   <li>"[CardName] gains '[...] cannot be broken.' until the end of your opponent's turn."
     *       — the same self-shield over a longer duration (29-058R Ardyn)</li>
     * </ul>
     */
    static Consumer<GameContext> tryParseStandaloneShieldCannotBeBroken(
            String text, CardData source) {
        if (STANDALONE_ALL_FORWARDS_SHIELD_CANNOT_BE_BROKEN.matcher(text).find()) {
            return ctx -> {
                ctx.logEntry("Effect: All own Forwards cannot be broken until end of turn");
                ctx.shieldAllOwnForwards();
            };
        }
        if (source == null) return null;
        // Non-damage-only variant first: its quoted body would not satisfy the plain pattern,
        // but checking it first keeps the two from ever competing.
        Matcher nd = STANDALONE_SELF_SHIELD_CANNOT_BE_BROKEN_BY_NON_DMG.matcher(text);
        if (nd.find() && nd.group("subject").trim().equalsIgnoreCase(source.name())) {
            return ctx -> {
                boolean p1 = ctx.isP1();
                int count = p1 ? ctx.p1ForwardCount() : ctx.p2ForwardCount();
                for (int i = 0; i < count; i++) {
                    CardData c = p1 ? ctx.p1Forward(i) : ctx.p2Forward(i);
                    if (c.name().equalsIgnoreCase(source.name())) {
                        ctx.shieldCannotBeBrokenByNonDmg(new ForwardTarget(p1, i, ForwardTarget.CardZone.FORWARD));
                        return;
                    }
                }
                ForwardTarget acting = ctx.fieldSlotOf(source);
                if (acting != null) ctx.shieldCannotBeBrokenByNonDmg(acting);
            };
        }
        // The longer duration first. It cannot be reached by falling through the two below —
        // neither of their duration clauses matches "until the end of your opponent's turn" — but
        // asking for it here keeps the reading of the sentence in one place, and a widening of
        // either of those cannot quietly shorten Ardyn's shield to the current turn.
        Matcher opp = STANDALONE_SELF_SHIELD_CANNOT_BE_BROKEN_OPP_TURN.matcher(text);
        if (opp.find() && opp.group("subject").trim().equalsIgnoreCase(source.name())) {
            return ctx -> {
                ctx.logEntry(source.name() + " cannot be broken until the end of your opponent's turn");
                ctx.shieldSourceForwardUntilOpponentTurnEnd(source);
            };
        }
        Matcher m = STANDALONE_SELF_SHIELD_CANNOT_BE_BROKEN.matcher(text);
        if (!m.find()) {
            m = STANDALONE_SELF_SHIELD_CANNOT_BE_BROKEN_SIMPLE.matcher(text);
            if (!m.find()) return null;
        }
        String subject = m.group("subject").trim();
        if (!subject.equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry(source.name() + " cannot be broken until end of turn");
            ctx.shieldSourceForward(source);
        };
    }
    static Consumer<GameContext> tryParseAllForwardsCannotBlock(String text) {
        if (!STANDALONE_ALL_FORWARDS_CANNOT_BLOCK.matcher(text).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: All Forwards cannot block this turn");
            ctx.barForwardsThisTurn(false, -1, null);
        };
    }
    static Consumer<GameContext> tryParseStandaloneCannotBeBlocked(String text, CardData source) {
        if (source == null) return null;
        Matcher m = STANDALONE_SELF_CANNOT_BE_BLOCKED.matcher(text);
        if (!m.find()) return null;
        String subject = m.group("subject").trim();
        if (subject.equalsIgnoreCase("it") || subject.equalsIgnoreCase("they")) return null;
        if (!subject.equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry(source.name() + " cannot be blocked this turn");
            ctx.setSourceForwardCannotBeBlocked(source);
        };
    }
    /**
     * "[Draw N card(s), ]all the Forwards/Characters you control [also] gain "This … cannot be chosen
     * by your opponent's …" until the end of the turn." — see
     * {@link ActionResolverPatterns#ALL_OWN_GAIN_CANNOT_BE_CHOSEN_EOT}. "Characters" takes in the
     * Backups and Monsters too.
     */
    static Consumer<GameContext> tryParseAllOwnGainCannotBeChosen(String text) {
        Matcher m = ALL_OWN_GAIN_CANNOT_BE_CHOSEN_EOT.matcher(text.trim());
        if (!m.matches()) return null;
        int draw = m.group("draw") != null ? Integer.parseInt(m.group("draw")) : 0;
        boolean characters = m.group("type").toLowerCase(java.util.Locale.ROOT).startsWith("character");
        String scope = m.group("scope").toLowerCase(java.util.Locale.ROOT);
        boolean bs = scope.contains("summon"), ba = scope.contains("abilit");
        return ctx -> {
            if (draw > 0) ctx.drawCards(draw);
            if (characters) ctx.shieldAllOwnCharactersCannotBeChosen(bs, ba);
            else            ctx.shieldAllOwnForwardsCannotBeChosen(bs, ba);
        };
    }

    /**
     * "Until the end of the turn, [Self] and the Card Name X and Card Name Y you control gain "This
     * Character cannot be chosen by your opponent's Summons or abilities."" — 25-102C Rosa's Shell —
     * or "… and the Forwards of cost 3 you control …" (21-121L Warrior of Light). The source by
     * identity, and every Character its controller has of each name, or of the type and printed
     * cost; the turn's shield, as the plain quoted grant gives. {@code null} unless the first
     * recipient is the source.
     */
    static Consumer<GameContext> tryParseSelfAndOthersGainCannotBeChosenUntilEot(String text, CardData source) {
        if (source == null) return null;
        Matcher m = UNTIL_EOT_SELF_AND_OTHERS_GAIN_CANNOT_BE_CHOSEN.matcher(text.trim());
        if (!m.matches() || !m.group("self").trim().equalsIgnoreCase(source.name())) return null;
        List<String> names = new ArrayList<>();
        if (m.group("names") != null)
            for (String n : m.group("names").split("(?i)\\s+and\\s+Card\\s+Name\\s+")) {
                // A bare "and" inside the list would be a second subject the split did not take.
                if (n.isBlank() || n.matches("(?i).*\\s+and\\s+.*")) return null;
                names.add(n.trim());
            }
        boolean forwardsOnly = m.group("type") != null && m.group("type").toLowerCase(Locale.ROOT).startsWith("forward");
        int cost = m.group("cost") != null ? Integer.parseInt(m.group("cost")) : -1;
        String others = names.isEmpty()
                ? "the " + m.group("type") + " of cost " + cost
                : "the Card Name " + String.join(" and Card Name ", names);
        String scope = m.group("scope").toLowerCase(Locale.ROOT);
        boolean bs = scope.contains("summon"), ba = scope.contains("abilit");
        return ctx -> {
            ctx.logEntry("Effect: " + source.name() + " and " + others
                    + " you control cannot be chosen by opponent's"
                    + (bs && ba ? " Summons or abilities" : bs ? " Summons" : " abilities") + " this turn");
            ForwardTarget self = ctx.fieldSlotOf(source);
            if (self != null) ctx.shieldCannotBeChosen(self, bs, ba);
            for (ForwardTarget t : ctx.ownFieldSlots()) {
                CardData c = ctx.targetCard(t);
                if (c == null) continue;
                boolean named = names.isEmpty()
                        ? (!forwardsOnly || t.zone() == ForwardTarget.CardZone.FORWARD || ctx.isForwardNow(c)) && c.cost() == cost
                        : names.stream().anyMatch(n -> CardFilters.meetsCardNameFilter(c, n));
                if (named) ctx.shieldCannotBeChosen(t, bs, ba);
            }
        };
    }

    /** Parses 3-051R Eight's shield from being chosen together with the next damage dealt to it becoming 0. */
    static Consumer<GameContext> tryParseSelfCannotBeChosenAndNextDamageZero(String text, CardData source) {
        Matcher m = SELF_CANNOT_BE_CHOSEN_AND_NEXT_DAMAGE_ZERO.matcher(text);
        if (!m.find() || source == null || !m.group("name").equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry(source.name() + " — cannot be chosen by opponent's Summons or abilities this turn, "
                    + "and the next damage dealt to it becomes 0");
            ctx.shieldNamedCardCannotBeChosen(source.name(), true, true);
            ForwardTarget self = ctx.fieldSlotOf(source);
            if (self != null) ctx.shieldNextIncomingDamage(self);
        };
    }

    /**
     * Parses standalone "cannot be chosen" protection effects:
     * <ul>
     *   <li>"Activate all the Forwards you control. They cannot be chosen by your opponent's Summons."</li>
     *   <li>"This Forward/Character cannot be chosen by your opponent's Summons or abilities."</li>
     *   <li>"[CardName] cannot be chosen by your opponent's Summons." (name must match {@code source})</li>
     *   <li>"The Job X [other than Y] Forwards you control cannot be chosen by your opponent's Summons."</li>
     * </ul>
     * Registered before {@link #tryParseNegateAllDamage} and {@link #tryParseAllFieldEffect}.
     */
    static Consumer<GameContext> tryParseCannotBeChosenStandalone(String text, CardData source) {
        // 1. Compound: "Activate all Forwards + They cannot be chosen"
        Matcher actM = STANDALONE_ACTIVATE_AND_CANNOT_BE_CHOSEN.matcher(text);
        if (actM.find()) {
            boolean bs = actM.group("scope").toLowerCase(java.util.Locale.ROOT).contains("summon");
            boolean ba = actM.group("scope").toLowerCase(java.util.Locale.ROOT).contains("abilit");
            boolean opponentOnly = actM.group("opponent") != null;
            return ctx -> {
                ctx.logEntry("Effect: Activate all own Forwards + cannot be chosen" + (opponentOnly ? " by opponent" : ""));
                ctx.applyMassFieldEffect(GameContext.MassAction.ACTIVATE, true, false, false, false, true, null, -1, null, -1, null, null);
                if (opponentOnly) ctx.shieldAllOwnForwardsCannotBeChosen(bs, ba);
                else              ctx.shieldAllOwnForwardsCannotBeChosenByAnyone(bs, ba);
            };
        }

        // 2. Job filter: "The Job X [other than Y] Forwards cannot be chosen"
        Matcher jobM = STANDALONE_JOB_CANNOT_BE_CHOSEN.matcher(text);
        if (jobM.find()) {
            String job  = jobM.group("job").trim();
            String excl = jobM.group("excl") != null ? jobM.group("excl").trim() : null;
            boolean bs  = jobM.group("scope").toLowerCase(java.util.Locale.ROOT).contains("summon");
            boolean ba  = jobM.group("scope").toLowerCase(java.util.Locale.ROOT).contains("abilit");
            return ctx -> {
                ctx.logEntry("Effect: Job " + job + " Forwards cannot be chosen by opponent");
                ctx.shieldJobForwardsCannotBeChosen(job, excl, bs, ba);
            };
        }

        // 3. Self-referential: "This Forward/Character cannot be chosen", as the whole text. Quoted
        //    inside a longer one it is handed to other cards, which this arm does not reach.
        Matcher selfM = STANDALONE_SELF_CANNOT_BE_CHOSEN.matcher(text.trim());
        if (selfM.matches() && source != null) {
            boolean bs = selfM.group("scope").toLowerCase(java.util.Locale.ROOT).contains("summon");
            boolean ba = selfM.group("scope").toLowerCase(java.util.Locale.ROOT).contains("abilit");
            String  nm = source.name();
            return ctx -> {
                ctx.logEntry("Effect: " + nm + " cannot be chosen by opponent");
                ctx.shieldNamedCardCannotBeChosen(nm, bs, ba);
            };
        }

        // 4. Named card: "[Name] cannot be chosen by your opponent's Summons/abilities"
        Matcher nameM = STANDALONE_NAMED_CANNOT_BE_CHOSEN.matcher(text);
        if (nameM.find() && source != null) {
            String nm   = nameM.group("name").trim();
            boolean bs  = nameM.group("scope").toLowerCase(java.util.Locale.ROOT).contains("summon");
            boolean ba  = nameM.group("scope").toLowerCase(java.util.Locale.ROOT).contains("abilit");
            // 2-103H Kain's lasts "until the beginning of your next turn": the opponent's turn is the one it is for.
            boolean nextTurn = UNTIL_YOUR_NEXT_TURN_BEGINS.matcher(text.substring(nameM.end())).lookingAt();
            if (nm.equalsIgnoreCase(source.name()))
                return ctx -> {
                    ForwardTarget own = nextTurn ? ctx.fieldSlotOf(source) : null;
                    if (own != null) { ctx.shieldCannotBeChosenUntilYourNextTurn(own, bs, ba); return; }
                    ctx.logEntry("Effect: " + nm + " cannot be chosen by opponent");
                    if (!nextTurn) ctx.shieldNamedCardCannotBeChosen(nm, bs, ba);
                };
        }

        // 5. Named card, no "your opponent's" qualifier: "[Name] cannot be chosen by Summons" — either player
        Matcher anyM = STANDALONE_NAMED_CANNOT_BE_CHOSEN_ANY_SUMMON.matcher(text);
        if (anyM.find() && source != null) {
            String nm = anyM.group("name").trim();
            if (nm.equalsIgnoreCase(source.name()))
                return ctx -> ctx.shieldNamedCardCannotBeChosenByAnySummon(nm);
        }

        // 6. "Name 1 Element. [Name] cannot be chosen … and if [Name] is dealt damage … becomes 0."
        //    (Hein-style: targeting immunity + damage nullification for the named element)
        Matcher heinM = STANDALONE_NAME_ELEMENT_IMMUNE_AND_NULLIFY_DAMAGE.matcher(text);
        if (heinM.find() && source != null) {
            String nm = heinM.group("name").trim();
            if (nm.equalsIgnoreCase(source.name()))
                return ctx -> {
                    ctx.adviseElementToShieldFrom();
                    String elem = ctx.selectElement("Name 1 Element (" + nm + " full protection):");
                    if (elem != null) {
                        ctx.logEntry("Effect: " + nm + " cannot be chosen by " + elem + " Summons/abilities; damage from them → 0 this turn");
                        ctx.shieldNamedCardCannotBeChosenByElement(nm, elem);
                        ctx.nullifyNamedCardDamageByElement(nm, elem);
                    }
                };
        }

        // 6b. "Name 1 Element. During this turn, if [Name] is dealt damage by abilities of the named
        //     Element, the damage becomes 0 instead." (Rubicante-style: ability-only damage
        //     nullification, no targeting immunity — unlike Hein's combined block above.)
        Matcher rubiM = STANDALONE_NAME_ELEMENT_NULLIFY_ABILITY_DAMAGE_ONLY.matcher(text);
        if (rubiM.find() && source != null) {
            String nm = rubiM.group("name").trim();
            if (nm.equalsIgnoreCase(source.name()))
                return ctx -> {
                    ctx.adviseElementToShieldFrom();
                    String elem = ctx.selectElement("Name 1 Element (" + nm + " damage nullification):");
                    if (elem != null) {
                        ctx.logEntry("Effect: " + nm + " — damage from " + elem + " abilities becomes 0 this turn");
                        ctx.nullifyNamedCardDamageByElementAbilityOnly(nm, elem);
                    }
                };
        }

        // 7. "Name 1 Element. [Name] cannot be chosen by Summons or abilities of the named Element this turn."
        Matcher elemM = STANDALONE_NAME_ELEMENT_AND_IMMUNE.matcher(text);
        if (elemM.find() && source != null) {
            String nm = elemM.group("name").trim();
            if (nm.equalsIgnoreCase(source.name()))
                return ctx -> {
                    ctx.adviseElementToShieldFrom();
                    String elem = ctx.selectElement("Name 1 Element (" + nm + " immunity):");
                    if (elem != null) {
                        ctx.logEntry("Effect: " + nm + " cannot be chosen by " + elem + " Summons/abilities this turn");
                        ctx.shieldNamedCardCannotBeChosenByElement(nm, elem);
                    }
                };
        }

        return null;
    }
    /**
     * Parses "[CardName] cannot be chosen by your opponent's abilities of Characters with the named
     * Job." — Jack Garland 27-111L. A standing shield read at choose time by
     * {@link MainWindow#shieldedFromNamedJobAbility}, against the Job named for this card as it
     * entered; this only claims the sentence so the blanket reader does not.
     */
    static Consumer<GameContext> tryParseCannotBeChosenByNamedJobAbilities(String text, CardData source) {
        Matcher m = FA_SELF_CANNOT_BE_CHOSEN_BY_NAMED_JOB_ABILITIES.matcher(text.trim());
        if (!m.matches() || source == null) return null;
        String nm = m.group("name").trim();
        if (!nm.equalsIgnoreCase(source.name())) return null;
        return ctx -> ctx.logEntry("Field ability: " + nm
                + " cannot be chosen by opponent's abilities of Characters with the named Job");
    }
    /**
     * Parses "[CardName] cannot be chosen by your opponent's Summons or abilities" held to one
     * player's turn — Capricious Thief 2-059C's "… during your opponent's turn." A standing shield
     * read at choose time by {@link MainWindow#grantedSelfCannotBeChosenByOpp}, against whose turn it
     * is; this only claims the sentence so the unwindowed reader does not.
     */
    static Consumer<GameContext> tryParseCannotBeChosenDuringTurn(String text, CardData source) {
        if (source == null) return null;
        CardData.TurnHeldChosenShield held = CardData.selfCannotBeChosenByOppInTurn(text, source.name());
        if (held == null) return null;
        String nm = source.name();
        return ctx -> ctx.logEntry("Field ability: " + nm + " cannot be chosen by opponent's "
                + held.scope() + " during " + (held.ownTurn() ? "its controller's" : "the opposing") + " turn");
    }
    /**
     * Parses "[Self] gains "[Self] cannot be chosen by your opponent's abilities." until the end of
     * your opponent's turn." — 26-085L Vrtra, 26-103L Azdaja. The end of the opponent's turn and
     * the beginning of the controller's next one bound the same window, whichever turn the card
     * entered on, and that is the lifetime {@link GameContext#shieldCannotBeChosenUntilYourNextTurn}
     * keeps.
     */
    static Consumer<GameContext> tryParseSelfGainsCannotBeChosenUntilOppTurnEnd(String text, CardData source) {
        if (source == null) return null;
        Matcher m = SELF_GAINS_CANNOT_BE_CHOSEN_UNTIL_OPP_TURN_END.matcher(text.trim());
        return m.matches() ? selfShieldUntilOppTurnEnd(m, source, 0) : null;
    }

    /**
     * Parses "Until the end of your opponent's turn, Yuffie gains +1000 power and "Yuffie cannot be
     * chosen by your opponent's Summons or abilities."" — 18-050L Yuffie. Both halves last as the
     * shield of {@link #tryParseSelfGainsCannotBeChosenUntilOppTurnEnd} does.
     */
    static Consumer<GameContext> tryParseSelfGainsPowerAndCannotBeChosenUntilOppTurnEnd(String text, CardData source) {
        if (source == null) return null;
        Matcher m = UNTIL_OPP_TURN_END_SELF_GAINS_POWER_AND_CANNOT_BE_CHOSEN.matcher(text.trim());
        return m.matches() ? selfShieldUntilOppTurnEnd(m, source, Integer.parseInt(m.group("power"))) : null;
    }

    /**
     * The shield, and the power when {@code power} is positive, that {@code m} gives {@code source}
     * until the beginning of its controller's next turn. {@code null} unless the card gaining it and
     * the card its quotation names are both the source.
     */
    private static Consumer<GameContext> selfShieldUntilOppTurnEnd(Matcher m, CardData source, int power) {
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        String inner = m.group("inner").trim();
        if (!inner.equalsIgnoreCase(source.name()) && !inner.matches("(?i)This\\s+(?:Forward|Character)")) return null;
        String scope = m.group("scope").toLowerCase(Locale.ROOT);
        boolean bs = scope.contains("summon"), ba = scope.contains("abilit");
        return ctx -> {
            ForwardTarget own = ctx.fieldSlotOf(source);
            if (own == null) {
                ctx.logEntry("Effect: " + source.name() + " is no longer on the field — no shield");
                return;
            }
            if (power > 0) ctx.boostUntilYourNextTurn(own, power);
            ctx.shieldCannotBeChosenUntilYourNextTurn(own, bs, ba);
        };
    }
    /**
     * Parses "[CardName] cannot become dull by your opponent's Summons or abilities."
     * Enforcement is handled in {@link GameContextImpl#dullP1Forward} / {@code dullP2Forward}
     * via {@link #hasCannotBeDulledByOppFieldAbility}.
     */
    static Consumer<GameContext> tryParseCannotBecomeDullOpp(String text, CardData source) {
        // 11-075C Biran grants himself the sentence for the turn, with Brave beside it: that is
        // tryParseUntilEotGainsPowerTraitsAndQuoted's, and nothing standing.
        if (UNTIL_EOT_GAINS_POWER_TRAITS_AND_QUOTED.matcher(text.trim()).matches()) return null;
        Matcher m = STANDALONE_NAMED_CANNOT_BECOME_DULL_OPP.matcher(text);
        if (!m.find() || source == null) return null;
        String nm = m.group("name").trim();
        if (!nm.equalsIgnoreCase(source.name())) return null;
        return ctx -> ctx.logEntry("Field ability: " + nm + " cannot become dull by opponent's Summons or abilities");
    }
    /**
     * Parses "[CardName] cannot be put into the Break Zone by [your] opponent's Summons or
     * abilities." Enforcement is handled in the {@link GameContextImpl} break wrappers via
     * {@link #hasCannotBePutIntoBzByOppFieldAbility}.
     */
    static Consumer<GameContext> tryParseCannotBePutIntoBzOpp(String text, CardData source) {
        Matcher m = STANDALONE_NAMED_CANNOT_BE_PUT_INTO_BZ_OPP.matcher(text);
        if (!m.find() || source == null) return null;
        String nm = m.group("name").trim();
        if (!nm.equalsIgnoreCase(source.name())) return null;
        return ctx -> ctx.logEntry("Field ability: " + nm + " cannot be put into the Break Zone by opponent's Summons or abilities");
    }
    /**
     * Parses "Activate all the Forwards you control. Until the end of the turn, all the
     * Forwards you control gain "&lt;protection&gt;" and "&lt;protection&gt;"." — mass activate
     * plus EOT protection grants for every own Forward.
     */
    static Consumer<GameContext> tryParseActivateAllOwnFwdsGainProtections(String text) {
        Matcher m = ACTIVATE_ALL_OWN_FWDS_GAIN_PROTECTIONS.matcher(text.trim());
        if (!m.matches()) return null;
        EnumSet<CardData.Trait> traits = EnumSet.noneOf(CardData.Trait.class);
        if (!addQuotedProtectionTraits(m.group("quotes"), traits)) return null;
        final EnumSet<CardData.Trait> grant = traits;
        return ctx -> {
            ctx.logEntry("Effect: Activate all own Forwards + protections until end of turn");
            ctx.applyMassFieldEffect(GameContext.MassAction.ACTIVATE, true, false, false, false, true,
                    null, -1, null, -1, null, null);
            ctx.applyMassFieldKeywordGrant(grant, true, false, false, true, null, -1, null, null);
        };
    }
    /**
     * Parses permanent and conditional "cannot attack or block" field ability texts:
     * <ol>
     *   <li>"[CardName] cannot attack or block." — unconditional; enforced via
     *       {@link CardData#cannotAttackOrBlock()}.</li>
     *   <li>"[CardName] cannot attack." — unconditional attack-only; enforced via field-ability check.</li>
     *   <li>"If you don't control a Card Name [X] Forward, [CardName] cannot attack or block."</li>
     *   <li>"If [N] or less [Name] Counter(s) are placed on [CardName], [CardName] cannot attack or block."</li>
     * </ol>
     * The consumer only logs; enforcement for cases 2–5 is handled in the game loop.
     */
    static Consumer<GameContext> tryParseStandaloneCannotAttackOrBlock(String text, CardData source) {
        if (source == null) return null;
        // 1. Simple: "[CardName] cannot attack or block."
        Matcher m1 = STANDALONE_CANNOT_ATTACK_OR_BLOCK.matcher(text);
        if (m1.find()) {
            String nm = m1.group("cardname").trim();
            if (nm.equalsIgnoreCase(source.name()))
                return ctx -> ctx.logEntry(nm + " — cannot attack or block (permanent field restriction)");
        }
        // 1b. Attack-only: "[CardName] cannot attack."
        Matcher m1b = STANDALONE_CANNOT_ATTACK.matcher(text);
        if (m1b.find()) {
            String nm = m1b.group("cardname").trim();
            if (nm.equalsIgnoreCase(source.name()))
                return ctx -> ctx.logEntry(nm + " — cannot attack (permanent field restriction)");
        }
        // 2. Conditional: "If you don't control Card Name X Forward, [subject] cannot attack or block."
        Matcher m2 = IF_DONT_CONTROL_CARD_NAME_FWD_CANNOT_ATTACK_OR_BLOCK.matcher(text);
        if (m2.find()) {
            String subject  = m2.group("subject").trim();
            String required = m2.group("required").trim();
            if (subject.equalsIgnoreCase(source.name()))
                return ctx -> ctx.logEntry(subject + " — cannot attack or block unless you control Card Name " + required + " Forward");
        }
        // 3. Counter-conditional: "If N or less [Name] Counters are placed on [target], [subject] cannot attack or block."
        Matcher m3 = IF_COUNTER_LIMIT_CANNOT_ATTACK_OR_BLOCK.matcher(text);
        if (m3.find()) {
            String subject     = m3.group("subject").trim();
            String counterName = m3.group("countername").trim();
            int    limit       = Integer.parseInt(m3.group("count"));
            if (subject.equalsIgnoreCase(source.name()))
                return ctx -> ctx.logEntry(subject + " — cannot attack or block if " + counterName + " Counters ≤ " + limit);
        }
        // 4. Opponent-no-forwards: "If your opponent doesn't control any Forwards, [CardName] cannot attack."
        Matcher m4 = IF_OPP_NO_FORWARDS_CANNOT_ATTACK.matcher(text);
        if (m4.find()) {
            String subject = m4.group("subject").trim();
            if (subject.equalsIgnoreCase(source.name()))
                return ctx -> ctx.logEntry(subject + " — cannot attack if opponent controls no Forwards");
        }
        return null;
    }
    /**
     * Parses "[Self] cannot be chosen by a Summon or an ability this turn and gains [traits] until
     * the end of the turn." — 2-065L Balthier's Fires of War.
     *
     * <p>The immunity binds both players, not just the opponent: nothing in the sentence names one,
     * so Balthier's own controller cannot target him either. That is the whole reason it does not
     * go through the opponent-scoped shield the rest of this family uses.
     *
     * <p>Declines when the sentence names a card other than the source — every primitive it calls
     * acts on the source, so a mismatch would shield the wrong Forward.
     */
    static Consumer<GameContext> tryParseSelfCannotBeChosenByAnyAndGainsTraits(String text, CardData source) {
        if (source == null) return null;
        Matcher m = SELF_CANNOT_BE_CHOSEN_BY_ANY_AND_GAINS_TRAITS.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        if (traits.isEmpty()) return null;
        return ctx -> {
            ctx.logEntry(source.name() + " cannot be chosen by any Summon or ability this turn");
            ctx.shieldSelfCannotBeChosenByAnySummonOrAbility(source);
            ctx.logEntry(source.name() + " gains " + traitNamesOnly(traits) + " until end of turn");
            ctx.boostSourceForward(source, 0, traits);
        };
    }
}
