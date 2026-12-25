package shufflingway;

import static shufflingway.ActionResolverPatterns.*;

import static shufflingway.ActionResolver.*;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;

/**
 * FieldAbility parsers split out of {@link ActionResolver}.
 *
 * <p>Bodies only: {@code ActionResolver} keeps every dispatch chain and calls these
 * through a wildcard static import, so call order -- which is load-bearing, because
 * matchers use {@code find()} -- is unchanged.
 */
final class ActionResolverFieldAbility {

	private ActionResolverFieldAbility() {}

    /**
     * The pattern is end-anchored, so a trailing use-restriction sentence would defeat it — Layle
     * 28-076C's grant is followed by "Each player can use this ability.".  Restrictions are
     * captured as flags on the ability rather than executed here, so matching against the stripped
     * text loses nothing.  {@code fullDescription}/{@code matchedPatternName} already strip before
     * dispatching; {@code parse()} does not, which is why it happens here.
     */
    static Consumer<GameContext> tryParseGainsQuotedFieldAbilityUntilEot(String text, CardData source) {
        if (source == null) return null;
        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;
        Matcher m = GAINS_QUOTED_FIELD_ABILITY_UNTIL_EOT.matcher(matchOn.trim());
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
        return grantedSelfFieldAbilityEffect(m.group("quoted").trim(), source);
    }
    /**
     * "[Self] gains "&lt;trigger&gt;" until the end of your next turn." — 15-018C Sabin. The sibling
     * of {@link #tryParseGainsQuotedFieldAbilityUntilEot} for the longer duration; only a trigger
     * whose effect parses is granted ({@code grantableTrigger}), and nothing else the quoted-grant
     * readers know is read at this duration.
     */
    static Consumer<GameContext> tryParseGainsQuotedTriggerUntilEndOfYourNextTurn(String text, CardData source) {
        if (source == null) return null;
        Matcher m = GAINS_QUOTED_UNTIL_END_OF_YOUR_NEXT_TURN.matcher(text.trim());
        if (!m.matches() || !m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
        final String granted = m.group("quoted").trim();
        if (!ActionResolverChoose.grantableTrigger(granted)) return null;
        return ctx -> ctx.grantSelfAutoAbilityUntilEndOfYourNextTurn(source, granted);
    }
    /**
     * "activate [Self] and [Self] gains …" — 28-097H Vaan. Split into its two effects, and claimed
     * only when both read: activating him without the grant, or the reverse, is not the card.
     */
    static Consumer<GameContext> tryParseActivateSelfAndSelfGains(String text, CardData source) {
        if (source == null) return null;
        Matcher m = ACTIVATE_SELF_AND_SELF_GAINS.matcher(text.trim());
        if (!m.matches()) return null;
        String self = m.group("subject").trim();
        if (!self.equalsIgnoreCase(source.name())) return null;
        Consumer<GameContext> activate = ActionResolverState.tryParseActivateNamedCard("activate " + self + ".", source);
        Consumer<GameContext> gains    = ActionResolver.parse(self + " gains " + m.group("rest").trim(), source);
        if (activate == null || gains == null) return null;
        return activate.andThen(gains);
    }
    /**
     * "Name 1 Element. [Self] gains "&lt;clause naming the Element&gt;." (This effect does not end
     * at the end of the turn.)" — 17-133S Scarmiglione.
     *
     * <p>The Element is substituted into the clause when the ability resolves, so what reaches
     * {@link ActionResolver#permanentGrantForSelfClause} is ordinary field-ability text and the
     * existing readers need no notion of "which Element did this card name". Scarmiglione's own
     * clause lands on {@code FA_OUTGOING_DAMAGE_DOUBLER}, whose {@code telem} group carries the
     * Element through to the two readers that can double damage to a Forward.
     *
     * <p>Every Element the picker can return is checked at parse time, not when it resolves. A
     * clause no grant primitive reads back would be granted silently and do nothing — and this
     * grant is permanent, so it would stay wrong for the rest of the game. Declining here leaves
     * the ability visibly unparsed instead, which is the fail-closed reading.
     */
    static Consumer<GameContext> tryParseNameElementThenGainsQuotedPermanent(String text, CardData source) {
        if (source == null) return null;
        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;
        Matcher m = NAME_ELEMENT_THEN_GAINS_QUOTED_PERMANENT.matcher(matchOn.trim());
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;

        final String template = m.group("quoted").trim();
        for (String e : Elements.ALL)
            if (permanentGrantForSelfClause(namedElementClause(template, e), source) == null) return null;

        return ctx -> {
            ctx.adviseElementOfOpposingForwards();
            String elem = ctx.selectElement("Name 1 Element (" + source.name() + "):");
            if (elem == null) return;
            Consumer<GameContext> grant =
                    permanentGrantForSelfClause(namedElementClause(template, elem), source);
            if (grant == null) return;
            ctx.logEntry("Effect: " + source.name() + " names " + elem);
            grant.accept(ctx);
        };
    }

    /**
     * Writes the named Element into a granted clause — "a Forward of the named Element" becomes
     * "a Fire Forward", "an Ice Forward".
     *
     * <p>The article is corrected because the result is granted text: it is logged to the player
     * and read back as an ordinary field ability, so "a Ice Forward" would be visible.
     */
    private static String namedElementClause(String template, String element) {
        String article = "AEIOU".indexOf(Character.toUpperCase(element.charAt(0))) >= 0 ? "an" : "a";
        return template.replaceAll(
                "(?i)\\ba\\s+(Forward|Backup|Monster|Character)\\s+of\\s+the\\s+named\\s+Element\\b",
                article + " " + element + " $1");
    }

    /**
     * Snovlinka 27-112H's first option: "[Self] gains [keywords] and "[ability]" (This effect
     * does not end at the end of the turn.)" — a keyword and a quoted field ability handed over
     * together, both outlasting the turn.
     *
     * <p>Both payloads or neither. The quoted clause goes through
     * {@link ActionResolver#permanentGrantForSelfClause} and the ability is declined outright if
     * that returns null: the two halves are one sentence, and granting the keyword alone would be
     * a weaker effect reported as the whole one — the failure the fail-closed rule exists for.
     *
     * <p>The keywords ride on {@code boostSourceForwardPermanently} with an amount of zero, which
     * is the permanent trait store every other outlasting keyword grant writes to. No new
     * primitive: what is new here is the pairing, not either payload.
     */
    static Consumer<GameContext> tryParseGainsKeywordsAndQuotedAbilityPermanent(String text, CardData source) {
        if (source == null) return null;
        Matcher m = GAINS_KEYWORDS_AND_QUOTED_ABILITY_PERMANENT.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;

        EnumSet<CardData.Trait> traits = parseTraits(m.group("keywords"));
        if (traits.isEmpty()) return null;
        Consumer<GameContext> granted = permanentGrantForSelfClause(m.group("quoted").trim(), source);
        if (granted == null) return null;

        return ctx -> {
            ctx.boostSourceForwardPermanently(source, 0, traits);
            granted.accept(ctx);
        };
    }

    /**
     * The subject is the source itself, so the clauses go through
     * {@link ActionResolver#permanentGrantForSelfClause} rather than the narrower
     * {@link ActionResolver#permanentGrantForClause} it delegates to: a self-grant can hand over a
     * readable field ability as well as a trigger-bearing auto ability, which is what Ifrit (XVI)
     * 29-001R / 26-003R's priming payoff does with its damage shield.
     */
    static Consumer<GameContext> tryParseGainsQuotedAbilitiesPermanent(String text, CardData source) {
        if (source == null) return null;
        Matcher m = GAINS_QUOTED_ABILITIES_PERMANENT.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;

        Consumer<GameContext> first = permanentGrantForSelfClause(m.group("q1").trim(), source);
        if (first == null) return null;
        String second = m.group("q2");
        if (second == null) return first;
        Consumer<GameContext> rest = permanentGrantForSelfClause(second.trim(), source);
        // Both halves or neither — a half-applied grant is worse than an unrecognised one.
        if (rest == null) return null;
        return ctx -> { first.accept(ctx); rest.accept(ctx); };
    }
    /**
     * Parses "[Self] gains +N power[, traits] (This effect does not end at the end of the turn.)"
     * — 8-147S Fordola's payoff, the outlasts-the-turn twin of the {@code SELF_POWER_BOOST}
     * followup handled inside the choose chain.
     *
     * <p>Rejects a match that grants neither power nor a trait, which the all-optional groups
     * would otherwise allow for a bare "X gains (This effect …)".
     */
    static Consumer<GameContext> tryParseSelfPowerBoostPermanent(String text, CardData source) {
        if (source == null) return null;
        Matcher m = SELF_POWER_BOOST_PERMANENT.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
        int amount = m.group("amount") != null ? Integer.parseInt(m.group("amount")) : 0;
        EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        if (amount == 0 && traits.isEmpty()) return null;
        return ctx -> ctx.boostSourceForwardPermanently(source, amount, traits);
    }
    /**
     * Parses "[Self] gains [traits | "[quoted]"] and [Self]'s power becomes N." — the no-duration
     * grant that lasts while the card stays on the field (Hyoh 16-097H, Ramza 16-017R, and the
     * printings that add the "(This effect does not end…)" reminder, Roche 29-076H and Young
     * Excenmille 23-100L).
     *
     * <p>Matched against the restriction-stripped text so a trailing "You can only use this
     * ability if …" sentence does not defeat the end anchor — the same treatment
     * {@link #tryParseGainsQuotedFieldAbilityUntilEot} gives it, and for the same reason: the
     * restriction is captured as a flag on the ability and gated at activation, not executed here.
     *
     * <p>A quoted clause that no grant primitive recognises declines the whole match rather than
     * applying the power half alone — half an ability is worse than an unparsed one.
     */
    static Consumer<GameContext> tryParseSelfGainsAndBasePowerBecomesPermanent(String text, CardData source) {
        if (source == null) return null;
        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;
        Matcher m = SELF_GAINS_AND_BASE_POWER_BECOMES_PERMANENT.matcher(matchOn.trim());
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
        if (!m.group("powersubject").trim().equalsIgnoreCase(source.name())) return null;
        int power = Integer.parseInt(m.group("power"));

        String quoted = m.group("quoted");
        EnumSet<CardData.Trait> traits = quoted != null
                ? EnumSet.noneOf(CardData.Trait.class)
                : parseTraits(m.group("traits"));
        Consumer<GameContext> grant = null;
        if (quoted != null) {
            grant = permanentGrantForSelfClause(quoted.trim(), source);
            if (grant == null) return null;
        }
        final Consumer<GameContext> quotedGrant = grant;
        return ctx -> {
            if (quotedGrant != null) quotedGrant.accept(ctx);
            ctx.setSourceForwardBasePowerPermanently(source, power, traits);
        };
    }
    /**
     * Parses "[Self] gains [traits] and "[quoted]"." — Ramza 16-017R's second Crystal ability,
     * which hands itself First Strike and Brave alongside a quoted multi-attack permission.
     *
     * <p>The trait-list twin of {@link #tryParseSelfGainsAndBasePowerBecomesPermanent}, and treated
     * the same way in every respect that matters: matched against the restriction-stripped text so
     * a trailing "You can only use this ability if …" cannot defeat the end anchor, and declining
     * the whole match when the quoted clause is one no grant primitive recognises rather than
     * applying the traits alone.
     *
     * <p>The traits go through {@code boostSourceForwardPermanently} with a zero power amount:
     * that primitive's power half is optional, and routing through it is what puts the traits in
     * the same permanent map every other outlasts-the-turn grant writes to.
     */
    static Consumer<GameContext> tryParseSelfGainsTraitsAndQuotedPermanent(String text, CardData source) {
        if (source == null) return null;
        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;
        Matcher m = SELF_GAINS_TRAITS_AND_QUOTED_PERMANENT.matcher(matchOn.trim());
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;

        EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        final int power = m.group("amount") != null ? Integer.parseInt(m.group("amount")) : 0;
        if (traits.isEmpty() && power == 0) return null;
        // A power grant with no reminder is how the standing field grants read ("Josef gains +2000
        // power and "When Josef attacks, …"" behind a board condition); only the reminder makes
        // this one an effect that outlasts the turn.
        if (power > 0 && m.group("perm") == null) return null;
        // The same sentence is printed by cards that grant it as a standing field ability —
        // Gilgamesh 18-074L behind a Damage gate, Firion 18-130L and 21-099H behind a board
        // condition — and those are enforced by the readers that scan field abilities
        // (MainWindow.maxAttacksPerTurn, FieldGrantCalculator), never by executing them. Only
        // the printed source separates the two readings, so it is the source that is asked:
        // where the card prints this wording as a field ability, this is that ability rather
        // than an effect to run, and the grant is neither permanent nor ours to apply.
        if (printsAsFieldAbility(matchOn.trim(), source)) return null;
        Consumer<GameContext> grant = permanentGrantForSelfClause(m.group("quoted").trim(), source);
        if (grant == null) return null;
        return ctx -> {
            ctx.boostSourceForwardPermanently(source, power, traits);
            grant.accept(ctx);
        };
    }
    /**
     * True when {@code source} prints {@code text} inside one of its field abilities — the
     * standing grants whose wording overlaps an executable one. Containment rather than
     * equality, because a gate the field ability prints ("If you control 5 or more
     * Characters, …") is stripped before the grant behind it reaches a parser.
     */
    private static boolean printsAsFieldAbility(String text, CardData source) {
        for (FieldAbility fa : source.fieldAbilities())
            if (fa.effectText() != null
                    && fa.effectText().toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT)))
                return true;
        return false;
    }

    static Consumer<GameContext> tryParseOppFwdsLoseAllAbilitiesEot(String text) {
        Matcher m = OPP_FWDS_LOSE_ALL_ABILITIES_EOT.matcher(text);
        if (!m.matches()) return null;
        final String job = m.group("job");
        if (job == null) return ctx -> ctx.oppForwardsLoseAllAbilitiesUntilEndOfTurn();
        return ctx -> {
            ctx.logEntry("Effect: All Job " + job + " Forwards opponent controls lose all their abilities until end of turn");
            boolean oppIsP1 = !ctx.isP1();
            int n = oppIsP1 ? ctx.p1ForwardCount() : ctx.p2ForwardCount();
            for (int i = 0; i < n; i++) {
                CardData c = oppIsP1 ? ctx.p1Forward(i) : ctx.p2Forward(i);
                if (c != null && ctx.effectiveHasJob(c, job))
                    ctx.targetLoseAllAbilitiesUntilEndOfTurn(new ForwardTarget(oppIsP1, i, ForwardTarget.CardZone.FORWARD));
            }
        };
    }

    /**
     * Parses "All [the] Characters [other than &lt;Elements&gt;] opponent controls lose all their
     * abilities until the end of the turn." — 2-138L Yuna's attack trigger, and the same sweep
     * unfiltered on 22-027R Shiva.
     *
     * <p>Sweeps all three field zones, which is what "Characters" means: the Forward-only sibling
     * above left Yuna's opponent their Backups and Monsters, so her ability was worth considerably
     * less than it prints. Anchored end to end like that sibling, and for the same reason — a sweep
     * of the whole board is the last effect that should be read out of the middle of a sentence.
     *
     * <p>The spared Elements are split here rather than in the context so the parse happens once
     * per printing instead of once per resolution; the set is fixed at parse time and never
     * written again, which is what lets the returned Consumer be reused.
     */
    static Consumer<GameContext> tryParseOppCharactersLoseAllAbilitiesEot(String text) {
        Matcher m = OPP_CHARACTERS_LOSE_ALL_ABILITIES_EOT.matcher(text.trim());
        if (!m.matches()) return null;
        Set<String> excluded = new LinkedHashSet<>();
        if (m.group("excludeelems") != null)
            for (String e : m.group("excludeelems").split("(?i)\\s+(?:and|or)\\s+"))
                excluded.add(e.trim());
        final Set<String> spared = Collections.unmodifiableSet(excluded);
        return ctx -> {
            ctx.logEntry("Effect: All Characters opponent controls"
                    + (spared.isEmpty() ? "" : " other than " + String.join(" and ", spared))
                    + " lose all their abilities until end of turn");
            ctx.opponentCharactersLoseAllAbilitiesUntilEndOfTurn(true, true, true, spared);
        };
    }

    /**
     * Parses "[Until the end of the turn,] all the Forwards opponent controls lose all their
     * abilities and N power[ until the end of the turn]." — 24-105R Malboro's parting shot.
     *
     * <p>Two sweeps over the same Forwards, run as one effect because the card prints them as one
     * sentence. Neither existing parser would take it: the ability-loss sibling above anchors with
     * {@code matches()} and the mass power sweep wants a number straight after "lose". Malboro had
     * been costing its controller a Monster for nothing.
     */
    static Consumer<GameContext> tryParseOppFwdsLoseAllAbilitiesAndPowerEot(String text) {
        Matcher m = OPP_FWDS_LOSE_ALL_ABILITIES_AND_POWER_EOT.matcher(text.trim());
        if (!m.matches()) return null;
        final int amount = Integer.parseInt(m.group("amount"));
        return ctx -> {
            ctx.logEntry("Effect: All Forwards opponent controls lose all abilities and "
                    + amount + " power until end of turn");
            ctx.oppForwardsLoseAllAbilitiesUntilEndOfTurn();
            ctx.applyMassFieldPowerBoost(-amount, true, false, true, false, null, -1, null, null, null);
        };
    }
    /** Reads a Forward-ability grant out of a field-ability text, or {@code null} if it is not one. */
    static ForwardAbilityGrant tryParseForwardAbilityGrant(String fieldText) {
        if (fieldText == null) return null;
        Matcher m = FIELD_GRANT_ABILITY_TO_FORWARDS.matcher(fieldText.trim());
        if (!m.matches()) return null;
        boolean affectsOpponent = m.group("who").toLowerCase(java.util.Locale.ROOT).startsWith("opponent");
        return new ForwardAbilityGrant(affectsOpponent, m.group("ability").trim());
    }

    /**
     * Recognises "The [Job X | Category Y | Element] Forwards [other than Z] you control gain
     * [Trait[s] and] "&lt;quotation&gt;."" — Yuna &amp; Tidus PR-111 and Snow &amp; Lightning
     * PR-158 — and returns a no-op, so {@link ActionResolver#parse} reports the sentence as read
     * without running anything. Both halves are continuous and reach the engine off
     * {@link CardData}: the keyword through {@code FieldGrantCalculator}, the quotation through
     * {@code MainWindow.filteredGrantedAutoAbilities} or {@code MainWindow.maxAttacksPerTurn}.
     *
     * <p>Must be dispatched ahead of the choose chain, which is the whole point of the guard rather
     * than a side effect of it. PR-158's quotation contains "choose 1 Character. Dull it and Freeze
     * it.", and {@code tryParseChooseCharacter} matches it with {@code find()} — claiming an effect
     * out of the middle of the sentence and running it with neither the trigger that gates it nor
     * the grantee it belongs to. The sentence had been reported as {@code ChooseCharacter /
     * DullAndFreeze} for exactly that reason.
     *
     * <p>Claims only what {@link CardData} honours: a quotation neither grant parser accepts leaves
     * the sentence unread rather than granting the keyword and dropping the rest.
     */
    static Consumer<GameContext> tryParseFilteredForwardsQuotedGrant(String text) {
        if (text == null) return null;
        if (CardData.parseFilteredAbilityGrant(text) == null
                && CardData.parseFilteredMaxAttacksGrant(text) == null) return null;
        return ctx -> { /* continuous field grant — applied off CardData, not run as an effect */ };
    }
    /**
     * Parses the "At the end of your turn, …" half of a granted ability into an effect that runs for
     * {@code grantee} — the Forward that received it, which is what self-references like "this
     * Forward" resolve to. Returns {@code null} when the grant is not an end-of-turn ability or its
     * effect is not supported.
     */
    static Consumer<GameContext> tryParseGrantedEndOfTurnEffect(String abilityText, CardData grantee) {
        if (abilityText == null || grantee == null) return null;
        Matcher m = GRANTED_AT_END_OF_YOUR_TURN.matcher(abilityText.trim());
        if (!m.matches()) return null;
        return parse(m.group("effect").trim(), grantee);
    }
    /**
     * Parses "At the end of your opponent's turn, &lt;effect&gt;" appearing inside an ability that
     * resolves now — 20-057L The Goddess's "When The Goddess enters the field, at the end of your
     * opponent's turn, break all the Forwards opponent controls with a Doom Counter on them."
     * The inner effect is queued as a one-shot rather than run.
     *
     * <p>Must be tried before any parser that would match the inner effect on its own: they all
     * use {@code find()}, so {@link #tryParseAllFieldEffect} would happily claim the "break all …"
     * tail and drop the delay, breaking the Forwards the moment the ability resolved.
     *
     * <p>Returns null for a bare-pronoun action ("break it"), which has no target of its own and
     * belongs to a preceding choose — {@code tryParseChooseThenEndOfOppTurnAction} owns that shape.
     *
     * <p>Also defers to {@code tryParseEndOfOppTurnPlayNamedOntoField}, which sits further down
     * the chain and cannot defend itself from here. 26-025C Kadaj removes itself from the game and
     * plays back "at the end of your opponent's turn" — from the <em>RFG zone</em>, which only that
     * parser knows. Resolving its inner text through the general chain would return Kadaj from the
     * wrong zone.
     */
    static Consumer<GameContext> tryParseEndOfOppTurnDelayedEffect(String text, CardData source) {
        Matcher m = AT_END_OF_OPP_TURN_DELAY_PREFIX.matcher(text.trim());
        if (!m.matches()) return null;
        if (AT_END_OF_OPP_TURN_PLAY_NAMED_ONTO_FIELD.matcher(text.trim()).matches()) return null;
        String inner = m.group("inner").trim();
        if (DELAYED_BARE_PRONOUN_ACTION.matcher(inner).find()) return null;
        Consumer<GameContext> innerEffect = parse(inner, source);
        if (innerEffect == null) return null;
        return ctx -> {
            ctx.logEntry("Queued for the end of your opponent's turn: " + inner);
            ctx.addEndOfOpponentTurnEffect(innerEffect);
        };
    }
    /**
     * Parses "&lt;base&gt;. If &lt;condition&gt;, &lt;upgrade&gt; instead." — a whole effect and the
     * whole effect that replaces it. 16-140S Sin, 17-048C Thief, 17-111C Chemist.
     *
     * <p>Replaces, never appends. All three were claimed by an ordinary {@code find()} parser off
     * the base sentence, which discarded the replacement outright — Sin broke its own controller's
     * Forwards at 6 damage where the card says it should spare them. The tempting repair, letting
     * the chain run the trailing sentence too, is strictly worse: that sentence parses on its own
     * only by dropping the condition in front of it, so the upgrade would land unconditionally
     * <em>on top of</em> the base.
     *
     * <p>Declines unless every part is understood — the condition, the base and the replacement.
     * That is what keeps it off the two much larger families sharing this wording. A replacement
     * pointing back at a chosen target ("deal it 8000 damage instead") does not parse standalone,
     * and a modal one ("select up to 2 of the 3 following actions instead") is resolved by
     * {@code AutoAbilityTriggers} rather than by a {@code Consumer}; both fail a check here and are
     * left to the parsers that already read them correctly.
     *
     * <p>The two target-state conditions are refused explicitly. {@link
     * ActionResolver#insteadConditionMet} throws on them by contract — they need a
     * {@link ForwardTarget} — and this parser has no target to offer.
     */
    static Consumer<GameContext> tryParseEffectThenConditionalInstead(String text, CardData source, int xValue) {
        Matcher m = EFFECT_THEN_CONDITIONAL_INSTEAD.matcher(text.trim());
        if (!m.matches()) return null;

        DamageInsteadCondition cond = parseDamageInsteadCondition(m.group("cond").trim());
        if (cond == null) return null;
        // "If you control …" is the older {@code tryParseControlGatedInsteadUpgrade}'s family, and
        // that parser sits four hundred lines earlier in parse(). Claiming those texts here would
        // have no effect on what runs and would still change what the name chain reports, which is
        // exactly the drift between the two chains this repo keeps having to reconcile. It carries
        // its own guard for 16-122R Marche's elided noun, so that case stays refused either way.
        if (cond instanceof DamageInsteadCondition.YouControl) return null;
        if (cond instanceof DamageInsteadCondition.TargetIsActive
                || cond instanceof DamageInsteadCondition.TargetIsMultiElement) return null;

        String baseText    = m.group("base").trim();
        String upgradeText = m.group("upgrade").trim();
        Consumer<GameContext> base    = parse(baseText, source, xValue);
        Consumer<GameContext> upgrade = parse(upgradeText, source, xValue);
        if (base == null || upgrade == null) return null;

        return ctx -> {
            boolean met = insteadConditionMet(ctx, cond);
            ctx.logEntry("Effect: " + (met ? upgradeText + " (instead)" : baseText));
            (met ? upgrade : base).accept(ctx);
        };
    }

    /**
     * Parses "Place N [Name] Counter(s) on all [the] Forwards [opponent controls|you control]."
     * (20-057L The Goddess.)
     */
    static Consumer<GameContext> tryParsePlaceCounterOnAllForwards(String text) {
        Matcher m = PLACE_COUNTER_ON_ALL_FORWARDS.matcher(text);
        if (!m.matches()) return null;
        int    count       = Integer.parseInt(m.group("count"));
        String counterName = m.group("name").trim();
        String control     = m.group("control");
        boolean opponentOnly = control != null && !control.toLowerCase().contains("you control");
        boolean selfOnly     = control != null &&  control.toLowerCase().contains("you control");
        String controlLabel  = opponentOnly ? " (opponent)" : selfOnly ? " (yours)" : "";
        return ctx -> {
            ctx.logEntry("Effect: Place " + count + " " + counterName
                    + " Counter(s) on all Forwards" + controlLabel);
            ctx.placeCountersOnAllForwards(counterName, count, opponentOnly, selfOnly);
        };
    }
    /**
     * Parses "Activate all [the] X. When N or more dull Characters are activated by this effect,
     * draw M card(s)." — 19-102L Refia.
     *
     * <p>The sweep half is delegated to {@link #tryParseAllFieldEffect}, so this parser owns only
     * the payoff. The count comes from {@link GameContext#lastMassActivateCount()} — what the
     * sweep woke up — rather than from a count of eligible cards taken beforehand: "activated by
     * this effect" excludes the ones that were already active, and a card can only be counted by
     * the code that changed it.
     *
     * <p>The payoff is a delayed auto ability (rule 11.8.17), so it goes on the Stack by itself.
     */
    static Consumer<GameContext> tryParseAllFieldActivateThenDraw(String text, CardData source) {
        Matcher m = ALL_FIELD_ACTIVATE_THEN_DRAW.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> sweep = tryParseAllFieldEffect(m.group("sweep"));
        if (sweep == null) return null;
        int threshold = Integer.parseInt(m.group("threshold"));
        int draw      = Integer.parseInt(m.group("draw"));
        Consumer<GameContext> payoff = afterPaying(true, source,
                "draw " + draw + (draw == 1 ? " card." : " cards."), 0, ctx -> ctx.drawCards(draw));
        return ctx -> {
            sweep.accept(ctx);
            int activated = ctx.lastMassActivateCount();
            if (activated < threshold) {
                ctx.logEntry("Effect: " + activated + " dull Character(s) activated — fewer than "
                        + threshold + ", no card drawn");
                return;
            }
            ctx.logEntry("Effect: " + activated + " dull Character(s) activated — draw " + draw);
            payoff.accept(ctx);
        };
    }

    /**
     * The unconditional twin of {@link #tryParseAllFieldActivateThenDraw}: "[sweep] and draw N
     * cards", joined by a plain "and" with no threshold counting what the sweep did — 11-035R
     * Setzer's even branch and 17-102L Hooded Man.
     *
     * <p>The sweep half is delegated to {@link #tryParseAllFieldEffect}, as it is above, so a
     * sweep that parser declines is declined here too rather than resolving as a bare draw.
     * <b>Must precede {@link #tryParseAllFieldEffect} in every dispatch chain</b>: that one
     * matches with {@code find()} and claims the sweep on its own, dropping the draw.
     */
    static Consumer<GameContext> tryParseAllFieldEffectAndDraw(String text) {
        Matcher m = ALL_FIELD_EFFECT_AND_DRAW.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> sweep = tryParseAllFieldEffect(m.group("sweep"));
        if (sweep == null) return null;
        int draw = Integer.parseInt(m.group("draw"));
        return ctx -> {
            sweep.accept(ctx);
            ctx.logEntry("Effect: Draw " + draw + " card(s)");
            ctx.drawCards(draw);
        };
    }

    /**
     * "Break all … . You receive damage equal to the number of Forwards broken by this effect." —
     * 3-147L Zodiark. The sweep read whole on its own, then the self-damage counted from
     * {@link GameContext#lastMassBreakForwardCount}. The sweep alone claimed this text before, and
     * the drawback that prices the board wipe never ran.
     */
    static Consumer<GameContext> tryParseBreakAllThenSelfDamagePerBroken(String text) {
        Matcher m = BREAK_ALL_THEN_SELF_DAMAGE_PER_BROKEN.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> sweep = tryParseAllFieldEffect(m.group("sweep").trim());
        if (sweep == null) return null;
        return ctx -> {
            sweep.accept(ctx);
            int broken = ctx.lastMassBreakForwardCount();
            ctx.logEntry("Effect: " + broken + " Forward(s) broken — you receive " + broken + " damage");
            if (broken > 0) ctx.dealDamageToSelf(broken);
        };
    }

    /**
     * "[sweep] and [effect]" where the effect is a clause of its own — 23-121L Cait Sith: "Freeze
     * all the Backups opponent controls and your opponent discards 1 card." The sweep guard
     * rightly refused the sweep with "and your opponent …" unread after it, and
     * {@code tryParseOpponentDiscard} then took the text under {@code find()} and dropped the
     * freeze.
     *
     * <p>Strict on purpose, since "and" also joins a sweep's own targets: it declines when
     * {@link #tryParseAllFieldEffect} reads the whole text (the two-sided "… and all the Backups you
     * control", 15-097H), and claims only when the sweep reads whole on its own and the tail
     * parses as an effect. {@link #tryParseAllFieldEffectAndDraw} keeps "and draw N".
     * <b>Must precede {@link #tryParseAllFieldEffect}</b> in every chain, as that one does.
     */
    static Consumer<GameContext> tryParseAllFieldEffectAndThen(String text, CardData source) {
        String body = text.trim();
        if (tryParseAllFieldEffect(body) != null) return null;
        Matcher m = ALL_FIELD_EFFECT_PATTERN.matcher(body);
        if (!m.lookingAt()) return null;
        Matcher and = SWEEP_AND_TAIL.matcher(body.substring(m.end()));
        if (!and.matches()) return null;
        Consumer<GameContext> sweep = tryParseAllFieldEffect(m.group().trim() + ".");
        if (sweep == null) return null;
        String tail = and.group("tail").trim();
        Consumer<GameContext> then = ActionResolver.parse(
                Character.toUpperCase(tail.charAt(0)) + tail.substring(1), source);
        if (then == null) return null;
        return ctx -> {
            sweep.accept(ctx);
            then.accept(ctx);
        };
    }

    /**
     * Parses 14-062L Titan, Lord of Crags: "Break all the Forwards with power less than [Self].
     * When N or more Forwards are put from the field into the Break Zone by this effect, [Self]
     * deals your opponent M point(s) of damage."
     *
     * <p>Kept out of the general mass-effect parser because its filter is a comparison against a
     * card on the field rather than a printed value, and because the payoff counts what the sweep
     * did. {@code applyMassFieldEffect} can express neither, which is why
     * {@link #tryParseAllFieldEffect} refuses a power filter instead of dropping it.
     *
     * <p>Self-named in both halves: the threshold is the carrier's own power and the damage is
     * dealt by the carrier, so a text naming another card is declined rather than quietly applied
     * to whatever printed it.
     *
     * <p><b>Must precede {@link #tryParseAllFieldEffect} in every dispatch chain.</b> That one now
     * declines this text, so the order is not load-bearing for correctness — but a future widening
     * that made it accept a power filter would silently take this back.
     */
    /**
     * Parses 17-079L Shadow Lord's naming, sweep and payoff as one effect; see
     * {@link ActionResolverPatterns#NAME_JOB_BREAK_NAMED_OR_JOB}. The payoff reads the sweep's own
     * tally, so a Forward that could not be broken does not count toward the damage, and it goes on
     * the Stack by itself: "When 3 or more …" is a delayed auto ability (rule 11.8.17).
     */
    static Consumer<GameContext> tryParseNameJobBreakNamedOrJob(String text, CardData source) {
        if (source == null) return null;
        Matcher m = NAME_JOB_BREAK_NAMED_OR_JOB.matcher(text.trim());
        if (!m.matches()) return null;
        boolean hasPayoff = m.group("threshold") != null;
        if (hasPayoff && !m.group("dmgcard").trim().equalsIgnoreCase(source.name())) return null;
        String printedJob = m.group("job").trim();
        int threshold = hasPayoff ? Integer.parseInt(m.group("threshold")) : 0;
        int amount    = hasPayoff ? Integer.parseInt(m.group("amount"))    : 0;
        Consumer<GameContext> payoff = afterPaying(true, source,
                source.name() + " deals you " + pointsOfDamage(amount), 0, ctx -> ctx.dealDamageToSelf(amount));

        return ctx -> {
            // Against the opponent: the sweep takes both sides, so a Job the AI shortlists from its
            // own field would break its own Forwards.
            String named = ctx.selectJobNamedAgainstOpponent();
            if (named == null) {
                ctx.logEntry("Effect: No Job named — nothing is broken");
                return;
            }
            ctx.logEntry("Effect: " + source.name() + " names Job " + named
                    + " — break all Forwards with Job " + named + " or Job " + printedJob);
            Predicate<ForwardTarget> eitherJob = t -> {
                CardData c = ctx.targetCard(t);
                return c != null && (ctx.effectiveHasJob(c, named) || ctx.effectiveHasJob(c, printedJob));
            };
            ctx.applyMassFieldEffect(GameContext.MassAction.BREAK, true, false, false, false, false,
                    null, -1, null, -1, null, null, EnumSet.noneOf(CardData.Trait.class),
                    null, null, null, null, null, eitherJob);
            if (!hasPayoff) return;
            int broken = ctx.lastMassBreakForwardCount();
            if (broken < threshold) {
                ctx.logEntry("Effect: " + broken + " Forward(s) broken — fewer than " + threshold
                        + ", no damage dealt");
                return;
            }
            ctx.logEntry("Effect: " + broken + " Forward(s) broken — " + source.name()
                    + " deals you " + amount + " point(s) of damage");
            payoff.accept(ctx);
        };
    }

    /** "1 point of damage." */
    private static String pointsOfDamage(int amount) {
        return amount + (amount == 1 ? " point" : " points") + " of damage.";
    }

    static Consumer<GameContext> tryParseBreakForwardsBelowSelfPower(String text, CardData source) {
        if (source == null) return null;
        Matcher m = BREAK_FORWARDS_BELOW_SELF_POWER.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("card").trim().equalsIgnoreCase(source.name())) return null;

        boolean hasPayoff = m.group("threshold") != null;
        if (hasPayoff && !m.group("dmgcard").trim().equalsIgnoreCase(source.name())) return null;
        int threshold = hasPayoff ? Integer.parseInt(m.group("threshold")) : 0;
        int amount    = hasPayoff ? Integer.parseInt(m.group("amount"))    : 0;
        // "When 5 or more …" is a delayed auto ability (rule 11.8.17), on the Stack by itself.
        Consumer<GameContext> payoff = afterPaying(true, source,
                source.name() + " deals your opponent " + pointsOfDamage(amount), 0, ctx -> {
                    if (ctx.dealDamageToOpponent(amount) > 0) ctx.fireDealtDamageToOpponent(source);
                });

        return ctx -> {
            int broken = ctx.breakForwardsWithPowerBelow(source);
            if (!hasPayoff) return;
            if (broken < threshold) {
                ctx.logEntry("Effect: " + broken + " Forward(s) broken — fewer than " + threshold
                        + ", no damage dealt");
                return;
            }
            ctx.logEntry("Effect: " + broken + " Forward(s) broken — " + source.name()
                    + " deals your opponent " + amount + " point(s) of damage");
            payoff.accept(ctx);
        };
    }

    /**
     * Parses "Remove all [the] &lt;types&gt; [on the field] [&lt;control&gt;] [other than &lt;name&gt;]
     * [and all cards in &lt;whose&gt; Break Zone] from the game."
     *
     * <p>The sweep goes through the same {@code applyMassFieldEffect} the Break and Dull sweeps
     * use, with {@link GameContext.MassAction#REMOVE_FROM_GAME} — so the leave-the-field shields
     * hold against it exactly as they do against a single removal, which is what the rules say and
     * what {@code find()}-claiming it as a card-name removal never gave it.
     *
     * <p>The Break Zone half, where a printing has one, runs after the field half. That is the
     * printed order, and it matters: the field sweep puts its cards out of the game rather than
     * into a Break Zone, so nothing it touches can arrive in time to be swept twice — but a reader
     * coming to this later should not have to work that out from the code.
     */
    static Consumer<GameContext> tryParseRemoveAllFieldFromGame(String text) {
        Matcher m = REMOVE_ALL_FIELD_FROM_GAME.matcher(text.trim());
        if (!m.matches()) return null;

        String  tgtLower     = m.group("targets").toLowerCase();
        boolean inclForwards = tgtLower.contains("forward") || tgtLower.contains("character");
        boolean inclBackups  = tgtLower.contains("character");
        boolean inclMonsters = tgtLower.contains("monster")  || tgtLower.contains("character");

        String  control      = m.group("control");
        boolean opponentOnly = control != null && !control.toLowerCase().contains("you control");
        boolean selfOnly     = control != null &&  control.toLowerCase().contains("you control");
        String  excludeName  = m.group("exclude") != null ? m.group("exclude").trim() : null;
        String  bz           = m.group("bz");
        boolean bzOpponentOnly = bz != null && bz.toLowerCase().contains("opponent");

        return ctx -> {
            ctx.logEntry("Effect: Remove all " + m.group("targets")
                    + (control != null ? " " + control : "")
                    + (excludeName != null ? " other than " + excludeName : "")
                    + " from the game");
            // All of it leaves at once, so what shields a Break Zone from the field (27-126S Sphene) still does:
            // the zones go first, while the field is there to be asked.
            if (bz != null) {
                if (bzOpponentOnly) ctx.removeAllOpponentBzFromGame();
                else                ctx.removeAllBreakZonesFromGame();
            }
            ctx.applyMassFieldEffect(GameContext.MassAction.REMOVE_FROM_GAME,
                    inclForwards, inclBackups, inclMonsters, opponentOnly, selfOnly,
                    null, -1, null, -1, null, null,
                    EnumSet.noneOf(CardData.Trait.class), null, excludeName);
        };
    }

    /**
     * Parses Baron Guardsman 17-072H's "name 1 card type. Remove all the cards of named card type
     * in your opponent's Break Zone from the game." Both sentences are one decision, so they are
     * one primitive; see {@link GameContext#nameCardTypeRemoveAllOfTypeFromOppBzFromGame}.
     */
    static Consumer<GameContext> tryParseNameCardTypeRemoveOppBzFromGame(String text) {
        if (!NAME_CARD_TYPE_REMOVE_OPP_BZ_FROM_GAME.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Name 1 card type, remove all of it from opponent's Break Zone");
            ctx.nameCardTypeRemoveAllOfTypeFromOppBzFromGame();
        };
    }

    /**
     * Whether a sweep match consumed its own clause to the end, rather than stopping on a word
     * {@link ActionResolverPatterns#ALL_FIELD_EFFECT_PATTERN} could not read and leaving the rest
     * of the clause to be discarded by {@code find()}.
     *
     * <p>True when the match ends on a sentence terminator (its optional trailing {@code [.!]} was
     * taken, so whatever follows is a separate sentence), or at the end of the text, or on the
     * punctuation that begins one. Anything else is an unread qualifier.
     *
     * <p>A trailing bare "instead" is the one exception, and it is not a qualifier at all: it
     * belongs to the replacement construction around the sweep — "Activate it. If you have cast
     * Card Name Alexander this turn, activate all the Backups you control instead." (1-082R, and
     * 8-050C and 23-081C the same way). The sweep itself is complete before the word; refusing it
     * would take the upgrade off three printings whose filters are read correctly.
     *
     * <p>The corpus check is {@code tools/probes/SweepGuardScan.java}.
     */
    private static boolean clauseReadWhole(String text, Matcher m) {
        String matched = m.group();
        if (matched.endsWith(".") || matched.endsWith("!")) return true;
        String rest = text.substring(m.end()).trim();
        if (rest.isEmpty()) return true;
        if (SWEEP_TRAILING_INSTEAD.matcher(rest).matches()) return true;
        char c = rest.charAt(0);
        return c == '.' || c == '!' || c == '"';
    }

    /**
     * Parses "[action] all [the] [element] [targets] [of cost X] [control]".
     *
     * <p>Supported actions: Break, dull, freeze, dull and freeze, Activate.
     * <p>Supported targets: Forwards, Backups, Forwards and Monsters, Characters.
     */
    static Consumer<GameContext> tryParseAllFieldEffect(String text) {
        Matcher two = ALL_FIELD_EFFECT_TWO_SIDED.matcher(text.trim());
        if (two.matches()) {
            // Each half is an ordinary one-sided sweep, parsed as one. Both must be read whole or
            // neither runs: Feolthanos breaking only the opponent's Forwards is the half-read this
            // replaces. The halves touch opposite sides, so running them in turn is simultaneous in
            // everything that matters.
            String action = two.group("action");
            Consumer<GameContext> first  = tryParseAllFieldEffect(action + " all the " + two.group("first") + ".");
            Consumer<GameContext> second = tryParseAllFieldEffect(action + " all the " + two.group("second") + ".");
            if (first == null || second == null) return null;
            return first.andThen(second);
        }
        Matcher m = ALL_FIELD_EFFECT_PATTERN.matcher(text);
        if (!m.find()) return null;
        // A power filter is captured only so it can be refused here: applyMassFieldEffect has no
        // power parameter to carry it, and honouring the sweep without it is the board wipe this
        // guard exists to prevent. tryParseBreakForwardsBelowSelfPower reads the one printing.
        if (m.group("powercmp") != null) return null;
        // A sweep that names nothing it sweeps can only be a misparse. Every filter group in the
        // pattern is optional and its end is unanchored, so a filter word the regex cannot read
        // ends the match early at "all the " — and because "control" trails "targets", the side
        // restriction is dropped with it and the sweep takes both players' whole boards. Five
        // printings were doing exactly that; the state and Card Name arms now read four of the
        // words involved, and this guard is what makes the next unread one fail closed instead of
        // becoming the sixth. The corpus check is tools/probes/SweepScan.java, which must print
        // nothing.
        if (m.group("targets") == null && m.group("job") == null
                && m.group("category") == null && m.group("name") == null) return null;
        // The same hole one level in: the guard above refuses a sweep that names nothing, but a
        // sweep can also name a target type and then drop a qualifier standing after it. The match
        // stops at the last word the pattern can read and find() discards the rest of the clause,
        // so the sweep runs wider than the printing — and, since "control" trails the filter
        // position, usually on both sides as well. 17-079L Shadow Lord broke every Forward on the
        // table for want of "with named Job", 5-063H lost "and 10 opponent controls", 11-138S lost
        // "with 8000 power or less" and 15-097H dropped the second half of a two-sided compound.
        //
        // Reaching a sentence terminator is what says the clause was read whole, and it is also
        // what keeps this guard off the sweeps that are merely followed by another sentence: a
        // trailing "You can only use this ability …" restriction is a CardData concern and lies
        // beyond a period the match already consumed, as does the "They gain …" back-reference
        // that 17-017H Sabin and 5-099H Illua still owe. Those keep parsing their sweep.
        if (!clauseReadWhole(text, m)) return null;

        String rawAction = m.group("action").toLowerCase().replaceAll("\\s+", " ");
        GameContext.MassAction action = switch (rawAction) {
            case "break"          -> GameContext.MassAction.BREAK;
            case "dull"           -> GameContext.MassAction.DULL;
            case "freeze"         -> GameContext.MassAction.FREEZE;
            case "dull and freeze"-> GameContext.MassAction.DULL_AND_FREEZE;
            case "activate"       -> GameContext.MassAction.ACTIVATE;
            default               -> null;
        };
        if (action == null) return null;

        String element   = m.group("element");
        // "all the Job Dancer and Card Name Dancer you control" (30-115R Mumor) takes what is either.
        Matcher either   = m.group("job") != null ? SWEEP_JOB_AND_CARD_NAME.matcher(m.group("job").trim()) : null;
        boolean jobOrName = either != null && either.matches();
        final String eitherJob  = jobOrName ? either.group("job").trim() : null;
        final String eitherName = jobOrName ? either.group("name").trim() : null;
        String job       = m.group("job") != null && !jobOrName ? m.group("job").trim() : null;
        String category  = m.group("category");
        String targets   = m.group("targets");
        // No explicit type ("all the Job Moogle you control", 5-152S Serah): every Character that answers.
        boolean inclForwards, inclBackups, inclMonsters;
        if (targets == null) {
            inclForwards = true; inclBackups = true; inclMonsters = true;
        } else {
            String tgtLower  = targets.toLowerCase();
            inclForwards = tgtLower.contains("forward") || tgtLower.contains("character");
            inclBackups  = tgtLower.contains("backup")  || tgtLower.contains("character");
            inclMonsters = tgtLower.contains("monster") || tgtLower.contains("character");
        }

        String costStr = m.group("cost");
        String costCmp = m.group("costcmp");
        // "of cost 5 and 10" (Deathgaze) and "of costs 2, 3, 5, 7, 11, and 13" (Zalera) are sets of
        // exact costs, which the single cost parameter cannot hold, so they move to the extra
        // filter and the parameter is left unset.
        String costList = m.group("costlist");
        int    costVal = costStr != null && costList == null ? Integer.parseInt(costStr) : -1;
        final Set<Integer> costSet = costList == null ? null
                : java.util.stream.Stream.concat(java.util.stream.Stream.of(costStr),
                        java.util.Arrays.stream(costList.split("\\D+")).filter(d -> !d.isEmpty()))
                  .map(Integer::parseInt).collect(java.util.stream.Collectors.toUnmodifiableSet());
        final String costJob = m.group("costjob") != null ? m.group("costjob").trim() : null;
        final int powerVal   = m.group("powerval") != null ? Integer.parseInt(m.group("powerval")) : -1;
        final boolean powerOrLess = "less".equalsIgnoreCase(m.group("powerdir"));
        final int counterMin = m.group("countermin") != null ? Integer.parseInt(m.group("countermin")) : -1;

        String excludeCostStr = m.group("excludecost");
        int    excludeCostVal = excludeCostStr != null ? Integer.parseInt(excludeCostStr) : -1;

        String control      = m.group("control");
        boolean opponentOnly = control != null && !control.toLowerCase().contains("you control");
        boolean selfOnly     = control != null && control.toLowerCase().contains("you control");

        String traitStr     = m.group("trait");
        EnumSet<CardData.Trait> traitFilter = parseTraits(traitStr);

        String counterRaw    = m.group("counter");
        String counterFilter = counterRaw != null ? counterRaw.trim() : null;

        String stateRaw    = m.group("state");
        String stateFilter = stateRaw != null ? stateRaw.trim().toLowerCase() : null;
        String nameRaw     = m.group("name");
        String nameFilter  = nameRaw != null ? nameRaw.trim() : null;

        String excludeRaw  = m.group("excludename");
        String excludeName = excludeRaw != null ? excludeRaw.trim() : null;
        // "other than Job Mage" spares a job, not a card name — 29-027L Shantotto, the corpus's
        // one printing of it. Routed to its own parameter rather than to excludeName, which
        // compares names and would spare only a card actually called "Job Mage": nothing, leaving
        // the sweep to take every Mage the printing protects. A Category exclusion has no printing
        // and no parameter, so it is still declined rather than half-applied.
        Matcher xj = excludeName != null ? SWEEP_EXCLUDE_JOB.matcher(excludeName) : null;
        boolean excludesJob = xj != null && xj.matches();
        if (excludeName != null && !excludesJob
                && excludeName.matches("(?i)^Category\\b.*")) return null;
        final String excludeJob      = excludesJob ? xj.group("job").trim() : null;
        final String excludeCardName = excludesJob ? null : excludeName;

        String actionLabel = switch (action) {
            case BREAK           -> "Break";
            case DULL            -> "Dull";
            case FREEZE          -> "Freeze";
            case DULL_AND_FREEZE -> "Dull & Freeze";
            case ACTIVATE        -> "Activate";
            case RETURN_TO_HAND  -> "Return to hand";
            // Reachable only through the choose chain's sweep followup (21-074L Neo Exdeath), not
            // through this parser's own action words — the label is here because the switch is
            // exhaustive over the enum, which is what made the compiler point at this line.
            case REMOVE_FROM_GAME -> "Remove from the game";
        };
        String tgtLabel     = targets != null ? targets
                : job != null ? "Job " + job
                : jobOrName ? m.group("job").trim()
                : category != null ? "Cat " + category
                : "Card Name " + nameFilter;
        String stateLabel   = stateFilter != null ? " " + stateFilter : "";
        String nameLabel    = nameFilter != null && targets != null ? " named " + nameFilter : "";
        String costLabel    = costVal >= 0
                ? " of cost " + costVal + (costCmp != null ? " or " + costCmp : "")
                : costSet != null ? " of cost " + costStr + costList
                : costJob != null ? " with cost = number of Job " + costJob + " you control" : "";
        String powerLabel   = powerVal >= 0 ? " with " + powerVal + " power or " + (powerOrLess ? "less" : "more") : "";
        String exclLabel    = excludeCostVal >= 0 ? " [not cost " + excludeCostVal + "]" : "";
        String exclNameLbl  = excludeCardName != null ? " [not " + excludeCardName + "]" : "";
        String exclJobLbl   = excludeJob != null ? " [not Job " + excludeJob + "]" : "";
        String controlLabel = opponentOnly ? " (opponent)" : selfOnly ? " (yours)" : "";
        String traitLabel   = traitStr != null ? " with " + traitStr.trim() : "";
        String counterLabel = counterFilter == null ? ""
                : counterMin > 0 ? " with " + counterMin + "+ " + counterFilter + " Counters"
                : " with a " + counterFilter + " Counter";
        String logMsg = actionLabel + " all" + stateLabel + " " + tgtLabel + nameLabel
                + traitLabel + costLabel + exclLabel + exclNameLbl + exclJobLbl + controlLabel
                + counterLabel + powerLabel;
        boolean needsExtra = costSet != null || costJob != null || powerVal >= 0 || counterMin > 0 || jobOrName;

        return ctx -> {
            ctx.logEntry("Effect: " + logMsg);
            // Read once, at resolution: the count is of the board the ability resolves against,
            // not of one the sweep has already started changing.
            int jobCount = costJob != null ? ctx.countSelfFieldCards(true, true, true, costJob, null) : -1;
            Predicate<ForwardTarget> extra = !needsExtra ? null : t -> {
                CardData c = ctx.targetCard(t);
                if (c == null) return false;
                if (jobOrName && !CardFilters.meetsJobFilter(c, eitherJob) && !CardFilters.meetsCardNameFilter(c, eitherName)) return false;
                if (costSet != null && !costSet.contains(c.cost())) return false;
                if (costJob != null && c.cost() != jobCount) return false;
                if (counterMin > 0 && ctx.getCounters(c, counterFilter) < counterMin) return false;
                if (powerVal >= 0) {
                    // Only Forwards have power; a Backup or Monster never meets a power filter.
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) return false;
                    int p = ctx.effectiveTargetPower(t);
                    if (powerOrLess ? p > powerVal : p < powerVal) return false;
                }
                return true;
            };
            // The wider overload only when there is something to put in it, so every sweep that
            // needs no extra filter still reaches the primitive it always did.
            if (extra == null)
                ctx.applyMassFieldEffect(action, inclForwards, inclBackups, inclMonsters,
                        opponentOnly, selfOnly, element, costVal, costCmp, excludeCostVal, job, category,
                        traitFilter, counterFilter, excludeCardName, stateFilter, nameFilter, excludeJob);
            else
                ctx.applyMassFieldEffect(action, inclForwards, inclBackups, inclMonsters,
                        opponentOnly, selfOnly, element, costVal, costCmp, excludeCostVal, job, category,
                        traitFilter, counterFilter, excludeCardName, stateFilter, nameFilter, excludeJob,
                        extra);
        };
    }
    /**
     * "[Activate/Dull/Freeze] all the … . They gain +N power / Keyword[s] until the end of the turn.
     * [effect]" — 17-017H Sabin and 5-099H Illua. The sweep parsed and "They gain …" was dropped:
     * read alone, "they" found no set, and the payoff never ran (Sabin's standalone reading even
     * boosted Sabin himself, the one Forward his sweep spares).
     *
     * <p>"They" is the set the sweep just named, and none of these sweeps moves a card, so the set is
     * re-derived by applying the sweep's own filter to the grant. That holds only while every filter
     * the sweep carries is one the grant primitive can also take — side, element, a single cost
     * comparison, category, and for power an excluded name. Any other filter declines the whole
     * text rather than widening the grant past the sweep. A trailing effect (Illua's second sweep)
     * must parse, or none of it is claimed.
     *
     * <p>17-016L Hien's grant is quoted — "This Forward can attack twice in the same turn." — and is
     * the one quotation read, through {@link GameContext#applyMassFieldMaxAttacks}.
     */
    static Consumer<GameContext> tryParseAllFieldEffectThenTheyGain(String text, CardData source) {
        Matcher tg = SWEEP_THEN_THEY_GAIN.matcher(text.trim());
        if (!tg.matches()) return null;
        String sweepText = tg.group("sweep").trim();
        Consumer<GameContext> sweep = tryParseAllFieldEffect(sweepText);
        if (sweep == null) return null;
        Matcher m = ALL_FIELD_EFFECT_PATTERN.matcher(sweepText);
        if (!m.find()) return null;
        String action = m.group("action").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        // Only sweeps that leave every card where it was, so the set they named is still the set.
        if (!Set.of("activate", "dull", "freeze", "dull and freeze").contains(action)) return null;
        for (String g : List.of("job", "name", "state", "trait", "counter", "costlist", "costjob",
                "powerval", "countermin", "excludecost"))
            if (m.group(g) != null) return null;

        String targets = m.group("targets");
        String tgt = targets == null ? "" : targets.toLowerCase(Locale.ROOT);
        boolean inclForwards = tgt.contains("forward") || tgt.contains("character");
        boolean inclMonsters = tgt.contains("monster") || tgt.contains("character");
        if (!inclForwards && !inclMonsters) return null;   // Backups hold no power and no keyword
        String control  = m.group("control");
        boolean opponentOnly = control != null && !control.toLowerCase(Locale.ROOT).contains("you control");
        boolean selfOnly     = control != null && control.toLowerCase(Locale.ROOT).contains("you control");
        String element  = m.group("element");
        String category = m.group("category");
        int    costVal  = m.group("cost") != null ? Integer.parseInt(m.group("cost")) : -1;
        String costCmp  = m.group("costcmp");
        String exclude  = m.group("excludename") != null ? m.group("excludename").trim() : null;
        if (exclude != null && exclude.matches("(?i)^(?:Job|Category)\\b.*")) return null;

        String quoted = tg.group("quoted");
        String grant  = quoted != null ? quoted.trim() : tg.group("grant").trim();
        Matcher power = THEY_GAIN_POWER.matcher(grant);
        Consumer<GameContext> grantFn;
        if (quoted != null) {
            // The only quotation read here; any other declines rather than being run as a bare
            // sentence against the wrong subject.
            if (!THEY_GAIN_ATTACK_TWICE.matcher(grant).matches() || !inclForwards) return null;
            grantFn = ctx -> {
                ctx.logEntry("Effect: They can attack twice this turn");
                ctx.applyMassFieldMaxAttacks(2, opponentOnly, selfOnly, element, costVal, costCmp,
                        category, exclude);
            };
        } else if (power.matches()) {
            int amount = Integer.parseInt(power.group("amount"));
            grantFn = ctx -> {
                ctx.logEntry("Effect: They gain +" + amount + " power until the end of the turn");
                ctx.applyMassFieldPowerBoost(amount, inclForwards, inclMonsters, opponentOnly, selfOnly,
                        element, costVal, costCmp, category, exclude);
            };
        } else if (THEY_GAIN_KEYWORDS.matcher(grant).matches()) {
            // The keyword grant takes no exclusion, so a sweep that spared a card cannot be matched.
            if (exclude != null) return null;
            EnumSet<CardData.Trait> traits = parseTraits(grant);
            grantFn = ctx -> {
                ctx.logEntry("Effect: They gain " + grant + " until the end of the turn");
                ctx.applyMassFieldKeywordGrant(traits, inclForwards, inclMonsters, opponentOnly, selfOnly,
                        element, costVal, costCmp, category);
            };
        } else {
            return null;
        }

        String rest = tg.group("rest").trim();
        Consumer<GameContext> then = rest.isEmpty() ? null : ActionResolver.parse(rest, source);
        if (!rest.isEmpty() && then == null) return null;
        return ctx -> {
            sweep.accept(ctx);
            grantFn.accept(ctx);
            if (then != null) then.accept(ctx);
        };
    }

    /**
     * Parses "All [the] Job X [targets] [you control] gain Keyword[, ...] until end of turn."
     */
    static Consumer<GameContext> tryParseAllFieldJobKeywordGrant(String text) {
        Matcher m = ALL_FIELD_JOB_KEYWORD_GRANT_PATTERN.matcher(text);
        if (!m.find()) return null;

        String job      = m.group("job").trim();
        String targets  = m.group("targets");
        boolean inclForwards = targets == null || targets.toLowerCase().contains("forward")
                            || targets.toLowerCase().contains("character");
        boolean inclMonsters = targets == null || targets.toLowerCase().contains("monster")
                            || targets.toLowerCase().contains("character");

        String control       = m.group("control");
        boolean opponentOnly = control != null && !control.toLowerCase().contains("you control");
        boolean selfOnly     = control != null &&  control.toLowerCase().contains("you control");

        EnumSet<CardData.Trait> traits = parseTraits(m.group("keywords"));
        if (traits.isEmpty()) return null;

        String traitNames = traitNamesOnly(traits);
        String typeLabel  = targets != null ? " " + targets : "";
        String controlLabel = opponentOnly ? " (opponent)" : selfOnly ? " (yours)" : "";
        String logMsg = "All Job " + job + typeLabel + controlLabel + " gain " + traitNames + " until end of turn";

        return ctx -> {
            ctx.logEntry("Effect: " + logMsg);
            ctx.applyMassFieldJobKeywordGrant(traits, inclForwards, inclMonsters,
                    opponentOnly, selfOnly, job);
        };
    }
    /**
     * Parses "All [the] [element] [targets] [of cost N or less/more] [you control] gain
     * Keyword[, Keyword2, ...] until end of turn."
     */
    static Consumer<GameContext> tryParseAllFieldKeywordGrant(String text) {
        Matcher m = ALL_FIELD_KEYWORD_GRANT_PATTERN.matcher(text);
        if (!m.find()) return null;

        String element  = m.group("element");
        String category = m.group("category");
        String targets  = m.group("targets");
        String tgtLower = targets.toLowerCase();
        boolean inclForwards = tgtLower.contains("forward") || tgtLower.contains("character");
        boolean inclMonsters = tgtLower.contains("monster") || tgtLower.contains("character");

        String costStr = m.group("cost");
        String costCmp = m.group("costcmp");
        int    costVal = costStr != null ? Integer.parseInt(costStr) : -1;

        String control       = m.group("control");
        boolean opponentOnly = control != null && !control.toLowerCase().contains("you control");
        boolean selfOnly     = control != null && control.toLowerCase().contains("you control");

        EnumSet<CardData.Trait> traits = parseTraits(m.group("keywords"));
        if (traits.isEmpty()) return null;

        String elemLabel    = element != null ? element + " " : "";
        String catLabel     = category != null ? "Category " + category + " " : "";
        String costLabel    = costVal >= 0 ? " of cost " + costVal + (costCmp != null ? " or " + costCmp : "") : "";
        String controlLabel = opponentOnly ? " (opponent)" : selfOnly ? " (yours)" : "";
        String traitNames   = traitNamesOnly(traits);
        String logMsg = "All " + elemLabel + catLabel + targets + costLabel + controlLabel + " gain " + traitNames + " until end of turn";

        return ctx -> {
            ctx.logEntry("Effect: " + logMsg);
            ctx.applyMassFieldKeywordGrant(traits, inclForwards, inclMonsters,
                    opponentOnly, selfOnly, element, costVal, costCmp, category);
        };
    }
    /**
     * Parses the quoted-protection twin of {@link #tryParseAllFieldKeywordGrant}: "[Until the end
     * of the turn,] all [the] [element] [targets] [you control] gain "&lt;protection&gt;"[ and
     * "&lt;another&gt;"] [until the end of the turn]." — 10-076H Titan's third option and 23-039R
     * Asura.
     *
     * <p>Granted the same way a keyword is, because that is what the quoted sentences amount to
     * here: each one is a protection with a {@link CardData.Trait} behind it, and the traits are
     * temporary for the turn either way. A quote with no such trait — "cannot be broken",
     * "cannot be chosen", a whole triggered ability — leaves the text unparsed rather than
     * granting the ones that were understood and dropping the rest.
     */
    static Consumer<GameContext> tryParseAllFieldQuotedProtectionGrant(String text) {
        Matcher m = ALL_FIELD_QUOTED_PROTECTION_GRANT.matcher(text.trim());
        if (!m.matches()) return null;
        // One end or the other has to carry the duration. A printing with neither is a permanent
        // field ability, which this must not shorten to a turn.
        if (m.group("pre") == null && m.group("post") == null) return null;

        EnumSet<CardData.Trait> traits = grantedProtectionTraits(m.group("grants"));
        if (traits == null) return null;

        String targets = m.group("targets");
        boolean inclForwards = true;   // both arms of the pattern name Forwards or Characters
        boolean inclMonsters = targets.toLowerCase(Locale.ROOT).contains("character");

        String element       = m.group("element");
        String control       = m.group("control");
        boolean opponentOnly = control != null && !control.toLowerCase(Locale.ROOT).contains("you control");
        boolean selfOnly     = control != null &&  control.toLowerCase(Locale.ROOT).contains("you control");

        String logMsg = "All " + (element != null ? element + " " : "") + targets
                + (opponentOnly ? " (opponent)" : selfOnly ? " (yours)" : "")
                + " gain " + traitNamesOnly(traits) + " until end of turn";
        return ctx -> {
            ctx.logEntry("Effect: " + logMsg);
            ctx.applyMassFieldKeywordGrant(traits, inclForwards, inclMonsters,
                    opponentOnly, selfOnly, element, -1, null, null);
        };
    }
}
