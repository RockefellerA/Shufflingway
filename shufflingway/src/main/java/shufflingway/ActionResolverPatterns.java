package shufflingway;

import java.util.regex.Pattern;

/**
 * Compiled regexes and literal constants for the {@code ActionResolver} family.
 *
 * <p>Split out of {@link ActionResolver} purely for size: these were already declared
 * far from the parsers that use them, so nothing here is more remote than it was.
 * Declaration order is preserved, because a few initialisers build on earlier ones.
 *
 * <p>The resolver classes pick these up through a wildcard static import, so they are
 * referenced by simple name exactly as before.
 */
final class ActionResolverPatterns {

    private ActionResolverPatterns() {}


    // =========================================================================================
    // Choose: target patterns and mixed-type selections
    // =========================================================================================
    /**
     * Matches the "Choose" targeted effect header:
     * "Choose [up to] N [condition] [element] [targets] [of cost X [or less|more]] [control] [zone]
     *  [separator] followup"
     * <ul>
     *   <li>Group {@code upto}      — present when "up to" precedes the count</li>
     *   <li>Group {@code count}     — number of cards to choose, or the literal "X" when the count
     *                                 is the ability's variable cost ("choose X dull Forwards" —
     *                                 25-057R Cutter, the corpus's only one). Callers that have an
     *                                 X value read it from there; callers that do not have to
     *                                 decline rather than parse the group as a number.</li>
     *   <li>Group {@code condition} — optional: "dull", "damaged", "attacking", "blocking",
     *                                 "attacking or blocking", or "active"</li>
     *   <li>Group {@code element}   — optional element name, e.g. "Fire", "Earth"</li>
     *   <li>Group {@code category}  — optional category filter, e.g. "VII" in "Category VII Forward"</li>
     *   <li>Group {@code targets}   — card type(s): "Forward(s)", "Forward(s) or Monster(s)",
     *                                 "Backup(s)", or "Character(s)"</li>
     *   <li>Group {@code cost}      — optional CP cost value, e.g. "3" in "of cost 3 or less"</li>
     *   <li>Group {@code costlist}  — optional comma-separated digits between the first cost and
     *                                 the final " or " term in "cost A, B, C or D" multi-value lists</li>
     *   <li>Group {@code costcmp}   — optional: "less", "more", "higher" (alias for "more"), or a digit value for
     *                                 "cost N or M" / "cost A, B, … or M" filters (absent = exact match)</li>
     *   <li>Group {@code control}   — optional: "opponent controls", "your opponent controls",
     *                                 or "you control"</li>
     *   <li>Group {@code excludekw}   — optional keyword to exclude, from "without 《Keyword》" (e.g. "Multicard")</li>
     *   <li>Group {@code excludename} — optional card name to exclude, from "other than Card Name X";
     *                                 also takes "other than Light or Dark", which names Elements
     *                                 (see {@link #ELEMENTS_ONLY_EXCLUSION})</li>
     *   <li>Group {@code zone}      — optional zone, e.g. "in your Break Zone" or
     *                                 "in your opponent's Break Zone"</li>
     *   <li>Group {@code followup}  — the action to apply to chosen targets</li>
     * </ul>
     */
    static final Pattern CHOOSE_CHARACTER_PATTERN = Pattern.compile(
            "(?i)Choose\\s+" +
                    "(?:(?<anycount>any\\s+number)|(?<upto>up\\s+to\\s+)?(?<count>\\d+|X))\\s+(?:of\\s+)?" +
                    "(?:(?<condition>dull|damaged|attacking or blocking|attacking|blocking|active)\\s+)?" +
                    "(?:(?<element>(?:Multi-Element|Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)(?:\\s+or\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*)\\s+)?" +
                    "(?:Category\\s+(?<category>.+?)(?=\\s+(?:cards?|Forwards?|Backups?|Characters?|Monsters?|Summons?))\\s+)?" +
                    // "Summon or Monster" (Citra 10-127H) is the Break Zone's own union, and the
                    // only one this alternation lacked: without the tail the phrase matched
                    // "Summon" alone, the leftover " or Monster" met no followup separator and the
                    // whole choice failed — leaving the trailing sentence for a find()-based parser
                    // below to claim on its own, selection and all silently dropped.
                    "(?<targets>cards?|Forwards?(?:\\s+(?:and/or|or)\\s+(?:Monsters?|Backups?))?|Monsters?|Backups?|Characters?" +
                    "|Summons?(?:\\s+(?:and/or|or)\\s+(?:Monsters?|Forwards?|Backups?))?" +
                    "|\\[Job\\s+\\([^)]+\\)\\]" +
                    "|\\[Card\\s+Name\\s+\\([^)]+\\)\\]" +
                    "|Card\\s+Name\\s+.+?\\s+Forwards?(?:\\s+or\\s+Job\\s+.+?\\s+Forwards?)*" +
                    "|Card\\s+Name\\s+\\S+(?:\\s+\\S+)*?(?:\\s+\\([^)]+\\))?(?:\\s+or\\s+Card\\s+Name\\s+\\S+(?:\\s+\\S+)*?(?:\\s+\\([^)]+\\))?)*" +
                    // Kept to one sentence: 26-099C Dragoon names a Job and a Card Name in a later one.
                    "|Job\\s+[^.]+?\\s+(?:and/)?or\\s+Card\\s+Name\\s+\\S+" +
                    "|Job\\s+.+?\\s+Forwards?(?:\\s+or\\s+Job\\s+.+?\\s+Forwards?)*" +
                    // The control clause ends the job phrase too — "Job Class Zero Cadet Characters
                    // you control" (Eight 3-051R). Without it the phrase ran to the full stop, took
                    // "you control" into the Job name and matched nobody, and the control group it
                    // belongs to came back null.
                    "|Job\\s+.+?(?=\\s+(?:of\\s+|other\\s+than|in\\s+your|from\\s+your" +
                    "|you\\s+control|(?:your\\s+)?opponent\\s+controls)|[,.]))" +
                    "(?:\\s+Cards?)?" +
                    // "1 Monster that is also a Forward" (Lann 10-017R, Relm 24-107L and four
                    // others) — a Monster some effect has made a Forward for the turn, which is a
                    // pool and not a card kind. Without it the phrase left " that is also a
                    // Forward" unmatched before the followup separator and the whole choice
                    // failed, so the trailing sentence was claimed on its own: Relm's "It gains
                    // +2000 power" was read as a self-boost and lent the power to Relm.
                    "(?:\\s+that\\s+(?:is|are)\\s+also\\s+(?:an?\\s+)?(?<alsoforward>Forwards?))?" +
                    // "1 Forward forming a party" (15-052C Chocobo) — an attacker declared alongside
                    // another, which is combat state rather than a card kind. Without it the phrase
                    // stopped at "Forward", the leftover words met no followup separator, and the
                    // choice failed outright.
                    "(?:\\s+(?<formingparty>forming\\s+a\\s+party))?" +
                    "(?:\\s+with\\s+(?<trait>Brave|Haste|First\\s+Strike))?" +
                    "(?:\\s+that\\s+(?<postcondition>entered\\s+the\\s+field\\s+this\\s+turn|entered\\s+this\\s+turn))?" +
                    "(?:\\s+without\\s+《(?<excludekw>[^》]+)》)?" +
                    // The inclusive counterpart of the arm above — "Choose 1 Forward with 《LB》 of
                    // cost 6 or less" (26-087R Odin). Without it the phrase left " with 《LB》"
                    // unmatched before the followup separator and the whole choice failed, so
                    // Odin's second action read as unimplemented.
                    "(?:\\s+with\\s+《(?<withkw>[^》]+)》)?" +
                    "(?:\\s+of\\s+(?:any|an)\\s+Element\\s+(?:except|other\\s+than)\\s+(?<excludeelem>" +
                    "(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
                    "(?:\\s+and\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*))?" +
                    // "of cost X or less" is the 《X》 the ability was paid with, not a printed
                    // number — 18-097R Rinoa, the same variable the count group above admits and
                    // for the same reason. Without it her choose header matched nothing at all,
                    // so the sentence never reached a followup.
                    "(?:\\s+of\\s+cost\\s+(?<cost>\\d+|X)" +
                    "(?:,\\s*(?<costlist>\\d+(?:\\s*,\\s*\\d+)*))?" +
                    "(?:\\s+or\\s+(?<costcmp>less|more|higher|\\d+))?)?" +
                    // "of the highest cost" (3-005C Imaginary Brawler) — a ceiling read off the
                    // board as the ability resolves rather than a printed number, so it carries no
                    // cost value at all. Its own clause rather than an arm of the one above: the
                    // words run in the other order ("of the highest cost", not "of cost the
                    // highest"), and what it yields is a sentinel the selection layer must resolve
                    // rather than a filter that can be applied as it stands.
                    "(?:\\s+of\\s+the\\s+(?<costsuper>highest)\\s+cost)?" +
                    // "with 9000 power or less" (Zodiark 23-016R) is the same constraint that
                    // "of power 9000 or less" states the other way round. Only the "of" spelling
                    // was here, so that card's opening choice matched nothing at all: the clause
                    // is optional, but what follows it is the mandatory followup separator, so the
                    // leftover "with 9000 power or less" sank the whole pattern. A digit has to
                    // come next either way, which keeps this clear of "with 《LB》" and of the
                    // trait clause above.
                    "(?:\\s+(?:of|with)\\s+(?:power\\s+)?(?<power>\\d+)(?:\\s+power)?(?:\\s+or\\s+(?<powercmp>less|more))?)?" +
                    "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls|you\\s+control))?" +
                    "(?:\\s+other\\s+than\\s+(?:Card\\s+Name\\s+)?(?<excludename>\\S(?:.*?\\S)?)" +
                    // "other than Card Name Leo, Light or Dark" (Leo 13-067L) — one "other than"
                    // governing a card name and then a list of Elements. Attached to the name
                    // rather than given a clause of its own because that is how it is printed;
                    // without it the lazy name group stopped at "Leo" and the comma became the
                    // followup separator, which swallowed the Elements *and* the "in your Break
                    // Zone" that followed them, so the choice read the field instead.
                    "(?:,\\s*(?<excludeelemlist>(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
                    "(?:\\s+(?:or|and)\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*))?)?" +
                    // Both orders are printed: "1 Forward you control other than X" and
                    // "1 Character other than X you control" (12-021R Necron and 16 others). Only
                    // the first has a place above, so without this the exclusion group — lazy, but
                    // bounded only by the followup separator — ran straight through the control
                    // clause and came back as "Necron you control", a name that matches nobody,
                    // while the control group stayed null and let the choice cross the table.
                    // Being optional and immediately after the lazy group, this is what the engine
                    // tries first, so the shorter exclusion wins whenever the clause is present.
                    "(?:\\s+(?<control2>(?:your\\s+)?opponent\\s+controls|you\\s+control))?" +
                    // "put in your Break Zone from the field during this turn" (Rydia 17-083C,
                    // Maenad 25-032C, Muraga Fennes 14-073R, Regis 12-122L) — a Break Zone choice
                    // narrowed to what arrived there from the field on this turn. It names the zone
                    // and a condition at once, which is why it is read here rather than through the
                    // "that …" post-condition slot further up: the words sit where the zone does.
                    //
                    // Ahead of the plain zone group and requiring the whole phrase, so it can only
                    // claim these four printings. Left to the plain group, the sentence matched as
                    // far as "Break Zone", the leftover " from the field during this turn" met no
                    // followup separator and the choice failed outright — which handed the trailing
                    // sentence to a find()-based parser below and dropped the selection.
                    "(?:\\s+put\\s+(?<bzfieldzone>(?:in|from)\\s+(?:your(?:\\s+opponent(?:'s)?)?|the)\\s+Break\\s+Zone)" +
                    "\\s+from\\s+the\\s+field\\s+during\\s+this\\s+turn)?" +
                    // "into" is a misprint for "in" on 2-049H Asura ("Choose 1 Character card of
                    // cost 2 or less into your Break Zone"), corrected on its Re-059H reprint.
                    // Safe to accept here because this group sits between the target descriptor and
                    // the followup separator: a card that puts something *into* the Break Zone says
                    // so after that separator, where this cannot reach it.
                    // "among all Break Zones" (B-026 Exdeath) is a third spelling of the both-zones
                    // scope its 7-087R printing writes as "from either player's Break Zone". It
                    // needs its own arm rather than another word in the list above: the preposition
                    // is "among" and the noun is plural, so neither half of that arm fits it.
                    "(?:\\s+(?<zone>(?:in(?:to)?|from)\\s+(?:your(?:\\s+opponent(?:'s)?)?|the|either\\s+player'?s|any\\s+player'?s)\\s+Break\\s+Zone" +
                    "|among\\s+all\\s+Break\\s+Zones))?" +
                    // The exclusion behind the zone — "up to 2 Category VII Characters in your Break
                    // Zone other than Card Name Aerith" (11-139S). Without it the category group ran
                    // on to "other than" and left "Card Name Aerith" as what was being chosen.
                    "(?:\\s+other\\s+than\\s+Card\\s+Name\\s+(?<excludename2>[^.,]+?)(?=\\s*[.,]))?" +
                    "(?:\\s+blocking\\s+" +
                    "(?:(?:a\\s+(?:Job\\s+)?(?<blockingjob>[^.,]+?)(?=\\s*[.,]))" +
                    "|(?<blockingname>[^.,]+?)(?=\\s*[.,])))?" +
                    "(?:[.]\\s+|\\s+and\\s+|,\\s*)" +
                    "(?<followup>.+)"
    );
    /**
     * An "other than" clause naming nothing but Elements — "other than Light or Dark" (Refia
     * 26-129R, Meia 11-101H, Lenna 3-144L, Golbez 17-140S). {@link #CHOOSE_CHARACTER_PATTERN}'s
     * {@code excludename} group takes it whole; {@code ActionResolver.excludedElementsOnly} reads it
     * back as Elements.
     */
    static final Pattern ELEMENTS_ONLY_EXCLUSION = Pattern.compile(
            "(?i)Multi-Element|(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
            "(?:\\s+(?:or|and)\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*"
    );
    /** The "Card Name " that may stand in front of {@link #CHOOSE_CHARACTER_PATTERN}'s excluded name. */
    static final Pattern CARD_NAME_ENDING = Pattern.compile("(?i)Card\\s+Name\\s+$");
    /**
     * Matches "Choose N [Job X … or Card Name Y] [targets] you control and N [targets] opponent
     * controls. [followup]" — one selection from the active player's side and one from the
     * opponent's side.
     *
     * <p>The optional qualifier covers 14-074C / 12-070C Monk, whose own side is restricted to
     * "1 Job Monk Forward or Card Name Monk Forward". Groups {@code job1} and {@code name1} are an
     * <em>either/or</em>, which is how the selection layer already reads a job and a card name
     * supplied together. Both are null for the unqualified form, which is every other card here.
     */
    static final Pattern CHOOSE_ONE_EACH_PATTERN = Pattern.compile(
        "(?i)Choose\\s+(?<count1>\\d+)\\s+" +
        "(?:Job\\s+(?<job1>[^.]+?)\\s+(?:Forwards?|Backups?|Characters?|Monsters?)" +
        "\\s+or\\s+Card\\s+Name\\s+(?<name1>[^.]+?)\\s+)?" +
        "(?<targets1>Forwards?|Backups?|Characters?|Monsters?)\\s+" +
        "you\\s+control\\s+and\\s+(?<count2>\\d+)\\s+" +
        "(?<targets2>Forwards?|Backups?|Characters?|Monsters?)\\s+" +
        "(?:your\\s+)?opponent\\s+controls[.]?\\s+" +
        "(?<followup>.+)"
    );

    /**
     * The rest of a "Job X or Card Name Y" count source after "Job " — 11-094C Zangetsu's "the Job
     * Ninja or Card Name Ninja you control". Groups {@code job} and {@code name}.
     */
    static final Pattern JOB_OR_CARD_NAME_REST = Pattern.compile("(?i)^(?<job>.+?)\\s+or\\s+Card\\s+Name\\s+(?<name>.+)$");

    /**
     * A text that divides damage among what it chose — "Divide N damage" or "split as you wish" —
     * the cheap test {@code ActionResolver.settleDivisionForStack} makes before reading it closely.
     */
    static final Pattern DIVISION_WORDING = Pattern.compile("(?i)\\bdivide\\s+\\d+\\s+damage\\b|\\bsplit\\s+as\\s+you\\s+wish\\b");

    /** The word "choose", counted by {@code ActionResolver.stackPickIsWholeChoice}. */
    static final Pattern CHOOSE_WORD = Pattern.compile("(?i)\\bchoose\\b");

    /**
     * A select menu anywhere in a text, behind a trigger or a condition as well as at its start
     * ("When Golbez attacks, select 1 from the following."). Its options are printed in quotation
     * marks and are this ability's own words, so {@code ActionResolver.withoutGrantedClauses} leaves
     * such a text whole. Unanchored, unlike {@link #SELECT_FOLLOWING_ACTIONS}: it only has to tell a
     * menu's quotation marks from a grant's.
     */
    static final Pattern SELECT_MENU_ANYWHERE = Pattern.compile("(?i)\\bselects?\\b[^.\"]*?\\bfollowing\\b");

    /**
     * A "choose" sentence that names a second set of cards after the first — "choose 1 Forward
     * opponent controls and up to 1 Backup … in your Break Zone" (27-027L Kefka), "… and 1 Forward
     * you control". The selection made as an ability goes on the Stack reads only the first set.
     */
    static final Pattern CHOOSE_COMPOUND_SET = Pattern.compile("(?i)\\bchoose\\b[^.]*?\\band\\s+(?:up\\s+to\\s+)?\\d");

    // =========================================================================================
    // "The former / the latter" pair effects
    // =========================================================================================
    /**
     * Matches "The former gains +N power until end of turn. Then, the former deals damage equal
     * to its power to the latter." — boost the former, then deal the (post-boost) power as damage to the latter.
     * Group {@code boost} = numeric power amount.
     */
    static final Pattern FORMER_BOOST_THEN_POWER_DAMAGE_TO_LATTER = Pattern.compile(
        "(?i)The\\s+former\\s+gains?\\s+\\+(?<boost>\\d+)\\s+power\\s+until\\s+(?:the\\s+)?end\\s+of\\s+" +
        "(?:(?:the|your)\\s+)?turn[.]\\s+Then[,]?\\s+the\\s+former\\s+deals?\\s+damage\\s+equal\\s+to\\s+" +
        "its\\s+power\\s+to\\s+the\\s+latter[.!]?"
    );
    /**
     * Matches "Choose 1 Forward you control other than [CardName]. During this turn, the next
     * damage dealt to it is dealt to [CardName] instead."
     * Groups: {@code shield} = excluded/redirect card name (first occurrence);
     *         {@code redirect} = redirect target name (second occurrence, should match {@code shield}).
     */
    static final Pattern CHOOSE_FORWARD_REDIRECT_TO_NAMED = Pattern.compile(
        "(?i)Choose\\s+1\\s+Forward\\s+you\\s+control\\s+other\\s+than\\s+(?<shield>[A-Za-z][^.]+?)[.!]\\s+" +
        "During\\s+this\\s+turn[,.]?\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+it\\s+" +
        "is\\s+(?:received\\s+by|dealt\\s+to)\\s+(?<redirect>[A-Za-z][^.!]+?)\\s+instead[.!]?"
    );
    /**
     * Matches "During this turn, the next damage dealt to the former is received by / dealt to the latter instead."
     * — one-shot damage redirect from former to latter, with an optional trailing bonus clause.
     * Group {@code suffix} = optional bonus text (e.g. BACKUP_CP_DRAW).
     */
    static final Pattern FORMER_LATTER_DAMAGE_REDIRECT = Pattern.compile(
        "(?i)During\\s+this\\s+turn[,.]?\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+the\\s+former\\s+" +
        "is\\s+(?:received\\s+by|dealt\\s+to)\\s+the\\s+latter\\s+instead[.!]?" +
        "(?<suffix>(?:\\s+.+)?)$",
        Pattern.DOTALL
    );
    /**
     * Matches "Until the end of the turn, the former gains +N power [and Traits]. Deal the latter N damage."
     * optionally followed by a bonus clause (e.g. BACKUP_CP_DRAW).
     * Groups: {@code boost} = power amount; {@code traits} = optional trait string;
     * {@code damage} = damage amount; {@code suffix} = optional trailing bonus text.
     */
    static final Pattern FORMER_BOOST_TRAITS_LATTER_DIRECT_DAMAGE = Pattern.compile(
        "(?i)Until\\s+the\\s+end\\s+of\\s+the\\s+turn[,.]?\\s+the\\s+former\\s+gains?\\s+" +
        "\\+(?<boost>\\d+)\\s+[Pp]ower" +
        "(?<traits>(?:\\s*(?:and|,)\\s*(?:Haste|First\\s+Strike|Brave))*)\\s*[.]\\s+" +
        "Deal\\s+the\\s+latter\\s+(?<damage>\\d+)\\s+damage[.!]?" +
        "(?<suffix>(?:\\s+.+)?)$",
        Pattern.DOTALL
    );
    /**
     * Matches "Until the end of the turn, the former loses [traits]. Then, the latter gains all
     * the abilities lost by the previous effect until the end of the turn."
     * Group {@code traits} = the comma/and-separated trait list (Haste, First Strike, Brave, etc.).
     */
    static final Pattern FORMER_LOSES_TRAITS_LATTER_GAINS = Pattern.compile(
        "(?i)Until\\s+the\\s+end\\s+of\\s+the\\s+turn[,.]?\\s+the\\s+former\\s+loses\\s+" +
        "(?<traits>[^.]+?)[.]\\s+Then[,.]?\\s+the\\s+latter\\s+gains\\s+all\\s+the\\s+abilities\\s+" +
        "lost\\s+by\\s+the\\s+previous\\s+effect\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?"
    );
    /**
     * Matches escalating BZ-count conditionals for former/latter: always dull former; if ≥N1
     * Card Name X in BZ dull latter; if ≥N2 freeze both; if ≥N3 opponent discards.
     */
    static final Pattern FORMER_DULL_LATTER_BZ_NAME_ESCALATE = Pattern.compile(
        "(?i)Dull\\s+the\\s+former[.]\\s+If\\s+you\\s+have\\s+(?<n1>\\d+)\\s+or\\s+more\\s+Card\\s+Name\\s+" +
        "(?<cardname>.+?)\\s+in\\s+your\\s+Break\\s+Zone[,.]?\\s+also\\s+dull\\s+the\\s+latter[.]\\s+" +
        "If\\s+you\\s+have\\s+(?<n2>\\d+)\\s+or\\s+more[,.]?\\s+also\\s+Freeze\\s+them[.]\\s+" +
        "If\\s+you\\s+have\\s+(?<n3>\\d+)\\s+or\\s+more[,.]?\\s+also\\s+your\\s+opponent\\s+discards\\s+" +
        "(?<discardN>\\d+)\\s+cards?\\s+from\\s+their\\s+hand[.!]?"
    );
    /**
     * Matches "Until the end of the turn, the former gains +N power and 'This Forward cannot
     * become dull by your opponent's Summons or abilities.' If you have received N damage or more,
     * also deal the latter damage equal to the highest power Forward you control."
     */
    static final Pattern FORMER_BOOST_DULL_IMMUNITY_COND_DAMAGE_LATTER = Pattern.compile(
        "(?i)Until\\s+the\\s+end\\s+of\\s+the\\s+turn[,.]?\\s+the\\s+former\\s+gains\\s+" +
        // The quote closes on ." — the grant's own full stop and then the delimiter, two characters
        // where a single \W slot used to sit. 13-053R Alexander, the one card in this shape, was
        // declined on that alone and fell through to the plain choose parser, which read the
        // selection and then neither half of the effect.
        "\\+(?<boost>\\d+)\\s+power\\s+and\\s+[\"']?This\\s+Forward\\s+cannot\\s+become\\s+dull\\s+" +
        "by\\s+your\\s+opponent.s\\s+Summons?\\s+or\\s+abilities[.!]?[\"']?\\s+" +
        "If\\s+you\\s+have\\s+received\\s+(?<dmgthresh>\\d+)\\s+(?:points?\\s+of\\s+)?damage\\s+or\\s+more[,.]?\\s+" +
        "also\\s+deal\\s+the\\s+latter\\s+damage\\s+equal\\s+to\\s+the\\s+highest\\s+power\\s+" +
        "Forward\\s+you\\s+control[.!]?"
    );
    /**
     * Matches "The former deals damage equal to its power to the latter."
     * — former deals its current power as damage to the latter (no boost).
     *
     * <p>Two wordings, one effect. 23-069C Narasimha and 16-078C Demonolith name the recipient
     * last ("deals damage equal to its power <b>to the latter</b>"); 2-093H Raubahn uses the
     * ditransitive form and names it first ("deals <b>the second</b> damage equal to its power").
     * "first one"/"second" are the same two chosen targets "former"/"latter" refer to, and "its"
     * is the former's power in both.
     */
    static final Pattern FORMER_DEALS_POWER_DAMAGE_TO_LATTER = Pattern.compile(
        "(?i)The\\s+(?:former|first(?:\\s+one)?)\\s+deals?\\s+" +
        "(?:damage\\s+equal\\s+to\\s+its\\s+power\\s+to\\s+the\\s+(?:latter|second(?:\\s+one)?)" +
        "|the\\s+(?:latter|second(?:\\s+one)?)\\s+damage\\s+equal\\s+to\\s+its\\s+power)[.!]?"
    );
    /**
     * Matches "Break the former. If [card] enters the field due to Warp, also break the latter."
     * — always break the former; break the latter only when the source entered via Warp.
     */
    static final Pattern FORMER_BREAK_COND_WARP_LATTER_BREAK = Pattern.compile(
        "(?i)Break\\s+the\\s+former[.!]?\\s+If\\s+.+?\\s+enters\\s+the\\s+field\\s+due\\s+to\\s+Warp[,.]?\\s+" +
        "also\\s+break\\s+the\\s+latter[.!]?"
    );
    /**
     * Matches "Deal the former N damage. If you control M or more Backups, also deal the latter N damage."
     * Groups: {@code dmg1} = former damage; {@code n} = backup threshold; {@code dmg2} = latter damage.
     */
    static final Pattern FORMER_DAMAGE_COND_BACKUP_COUNT_LATTER_DAMAGE = Pattern.compile(
        "(?i)Deal\\s+the\\s+former\\s+(?<dmg1>\\d+)\\s+damage[.!]?\\s+" +
        "If\\s+you\\s+control\\s+(?<n>\\d+)\\s+or\\s+more\\s+Backups?[,.]?\\s+" +
        "also\\s+deal\\s+the\\s+latter\\s+(?<dmg2>\\d+)\\s+damage[.!]?"
    );
    /**
     * Matches desc2 text "Backup with a cost equal to or less than that Forward in your Break Zone"
     * — a relative cost constraint that depends on the first chosen target at execution time.
     */
    static final Pattern DESC_BZ_BACKUP_COST_RELATIVE = Pattern.compile(
        "(?i)Backup\\s+with\\s+a\\s+cost\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+" +
        "(?:that\\s+Forward|the\\s+former)\\s+in\\s+(?:your|the)\\s+Break\\s+Zone"
    );
    /**
     * Matches Samurai 29-006C's former/latter effects: "Add the former to your hand. If the card
     * added to your hand is a Job [J] or Card Name [N], also deal the latter [D] damage."
     *
     * <p>The condition is asked of the card the recursion just took, which is the former itself —
     * nothing has to be remembered across the effect, only read before the move empties the slot.
     *
     * <p>Anchored end to end, and it has to be. The generic former/latter split looks for the last
     * " and " before "the latter" and falls back to the first comma after "the former"; here there
     * is no "and", so the comma in "…or Card Name Samurai, also deal…" became the split point and
     * handed the former half "Add it to your hand. If the card added to your hand is a Job Samurai
     * or Card Name Samurai" — no action at all, so the parser declined and the sentence fell
     * through to the plain choose chain, which read the opening selection and dropped the rest.
     * <ul>
     *   <li>Group {@code job}    — the Job prong of the condition</li>
     *   <li>Group {@code name}   — the Card Name prong</li>
     *   <li>Group {@code damage} — what the latter takes when either prong holds</li>
     * </ul>
     */
    static final Pattern FORMER_TO_HAND_IF_JOB_OR_NAME_DAMAGE_LATTER = Pattern.compile(
        "(?i)^Add\\s+the\\s+former\\s+to\\s+your\\s+hand[.!]?\\s+" +
        "If\\s+the\\s+card\\s+added\\s+to\\s+your\\s+hand\\s+is\\s+(?:an?\\s+)?" +
        "Job\\s+(?<job>.+?)\\s+or\\s+Card\\s+Name\\s+(?<name>.+?)\\s*,\\s*" +
        "also\\s+deal\\s+the\\s+latter\\s+(?<damage>\\d+)\\s+damage[.!]?$"
    );
    /**
     * Matches "If you have cast a Card Name [X] other than [X] this turn, also [effect]."
     * Fires when the ability owner has cast another copy of the named card earlier this turn.
     * Group {@code name} = the card name; group {@code effect} = the bonus effect text.
     */
    static final Pattern CAST_CARD_NAME_OTHER_BONUS = Pattern.compile(
        "(?i)[.]?\\s*If\\s+you\\s+have\\s+cast\\s+(?:a\\s+)?Card\\s+Name\\s+(?<name>.+?)" +
        "\\s+other\\s+than\\s+.+?\\s+this\\s+turn[,.]?\\s+also\\s+(?<effect>.+)"
    );
    /**
     * Matches "Choose [up to] N [desc1] and [up to] N [desc2]. [effects]"
     * where the effects text uses "the former" and "the latter" as pronouns for the two target groups.
     */
    static final Pattern CHOOSE_FORMER_LATTER_PATTERN = Pattern.compile(
        "(?i)^Choose\\s+(?<upTo1>up\\s+to\\s+)?(?<count1>\\d+)\\s+(?<desc1>.+?)" +
        "\\s+and\\s+(?<upTo2>up\\s+to\\s+)?(?<count2>\\d+)\\s+(?<desc2>.+?)[.]\\s*" +
        "(?<effects>.+)$",
        Pattern.DOTALL
    );

    // =========================================================================================
    // Target descriptors and identity phrase fragments
    // =========================================================================================
    /**
     * Parses a single target description in a CHOOSE_FORMER_LATTER clause:
     * "[condition] [element] CardType [of cost N [or less|more]] [control] [zone]"
     */
    static final Pattern TARGET_DESC_PATTERN = Pattern.compile(
        "(?i)^" +
        "(?:(?<condition>dull|damaged|attacking|blocking|active)\\s+)?" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<cardtype>Forwards?|Backups?|Characters?|Monsters?)" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<costcmp>less|more))?)?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "(?:\\s+other\\s+than\\s+(?<excludename>.+?))?" +
        "(?:\\s+(?<zone>(?:in|from)\\s+(?:your(?:\\s+opponent(?:'s)?)?|the)\\s+Break\\s+Zone))?" +
        "$"
    );
    /**
     * Matches "Choose N [type1] and N [type2] [control?]. [followup]"
     * — two cards of different types from the same pool.
     * Optional control qualifier ("opponent controls" / "you control"); if absent, any side is valid.
     */
    /**
     * "Choose 1 Forward and 1 Backup opponent controls. Dull the Forward and return the Backup to
     * its owner's hand. [rest]" — 1-052R, one action per chosen type. {@code a1}/{@code a2} are the
     * verbs with their objects cut out, so "a1 it" and "a2 it a2tail" are target actions.
     */
    static final Pattern CHOOSE_TYPE_AND_TYPE_SPLIT_ACTIONS = Pattern.compile(
        "(?i)^Choose\\s+1\\s+(?<t1>Forward|Backup|Monster)\\s+and\\s+1\\s+(?<t2>Forward|Backup|Monster)" +
        "(?:\\s+(?<control>opponent\\s+controls|you\\s+control))?[.]\\s+" +
        "(?<a1>[^.]+?)\\s+the\\s+\\k<t1>\\s+and\\s+(?<a2>\\w+)\\s+the\\s+\\k<t2>(?<a2tail>[^.]*)[.]" +
        "(?:\\s+(?<rest>.+))?$",
        Pattern.DOTALL
    );
    static final Pattern CHOOSE_TWO_MIXED_TYPES_PATTERN = Pattern.compile(
        "(?i)Choose\\s+(?<count1>\\d+)\\s+(?<type1>Forwards?|Backups?|Characters?|Monsters?)\\s+" +
        "and\\s+(?<count2>\\d+)\\s+(?<type2>Forwards?|Backups?|Characters?|Monsters?)" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+controls?))?[.]?\\s+" +
        "(?<followup>.+)"
    );
    /**
     * Matches Mont Leonis 22-113L's Break Zone recursion:
     * "Choose 1 [Elem] Forward of cost N or less in your Break Zone and 1 [Elem] Forward of cost M
     * or less in your Break Zone. If you control [cond], play them onto the field. They gain
     * [trait] until the end of the turn. Then, put K [type] you control into the Break Zone."
     *
     * <p>The control condition governs the whole tail — the play, the trait grant and the
     * sacrifice alike (official FAQ: with too few Backups "you also do not put a Backup into the
     * Break Zone"). The closing sacrifice sentence is optional so the pattern still describes the
     * shape without it.
     *
     * <p>Deliberately narrow. Only one card in the corpus has this text, and the pieces it is
     * built from ("choose … and …", a control gate, "play them onto the field") each already have
     * their own parsers that would otherwise claim fragments of it.
     */
    static final Pattern CHOOSE_TWO_BZ_FWD_PLAY_IF_CONTROL = Pattern.compile(
        "(?i)Choose\\s+1\\s+(?<elem1>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Forward\\s+" +
        "of\\s+cost\\s+(?<cost1>\\d+)\\s+or\\s+less\\s+in\\s+your\\s+Break\\s+Zone\\s+and\\s+" +
        "1\\s+(?<elem2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Forward\\s+" +
        "of\\s+cost\\s+(?<cost2>\\d+)\\s+or\\s+less\\s+in\\s+your\\s+Break\\s+Zone\\.\\s+" +
        "If\\s+you\\s+control\\s+(?<cond>[^,]+),\\s+play\\s+them\\s+onto\\s+the\\s+field\\.\\s+" +
        "They\\s+gain\\s+(?<trait>Haste|Brave|First\\s+Strike)\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?" +
        "(?:\\s+Then,\\s+put\\s+(?<sacn>\\d+)\\s+(?<sactype>Forwards?|Backups?|Monsters?|Characters?)\\s+" +
        "you\\s+control\\s+into\\s+the\\s+Break\\s+Zone\\.?)?"
    );
    /**
     * Matches "Choose up to N [type1], up to N [type2], and up to N [type3]. [followup]"
     * — up to one card of each of three different types.
     *
     * <p>The serial comma ahead of "and" is optional: 11-130L and B-039 Sephiroth print it,
     * 7-029H Kefka does not.
     *
     * <p>Each clause may carry its own "opponent controls" qualifier, and 14-102L Leviathan, Lord
     * of the Whorl repeats it on all three. Per clause rather than once for the sentence because
     * that is how the card is printed, and because the selection primitive takes the side filter
     * per call: nothing in the corpus mixes sides across the three, but reading the qualifier
     * where it appears is what lets the parser answer for the text rather than for a guess.
     * Groups {@code opp1} / {@code opp2} / {@code opp3} are non-null when their clause carries it.
     */
    static final Pattern CHOOSE_THREE_MIXED_TYPES_PATTERN = Pattern.compile(
        "(?i)Choose\\s+up\\s+to\\s+(?<count1>\\d+)\\s+(?<type1>Forwards?|Backups?|Characters?|Monsters?)" +
        "(?<opp1>\\s+(?:your\\s+)?opponent\\s+controls)?,\\s+" +
        "up\\s+to\\s+(?<count2>\\d+)\\s+(?<type2>Forwards?|Backups?|Characters?|Monsters?)" +
        "(?<opp2>\\s+(?:your\\s+)?opponent\\s+controls)?,?\\s+and\\s+" +
        "up\\s+to\\s+(?<count3>\\d+)\\s+(?<type3>Forwards?|Backups?|Characters?|Monsters?)" +
        "(?<opp3>\\s+(?:your\\s+)?opponent\\s+controls)?[.]?\\s+" +
        "(?<followup>.+)"
    );
    /**
     * Matches "Choose 1 Forward. [CardName] deals you N point(s) of damage.
     * If the cost of the Forward is equal to or less than the damage you have received, break it."
     * Groups: {@code name} — the card dealing the damage; {@code amount} — damage dealt.
     */
    static final Pattern CHOOSE_FORWARD_DEAL_SELF_DAMAGE_BREAK_IF_COST_LE_DAMAGE = Pattern.compile(
        "(?i)^Choose\\s+1\\s+Forward\\." +
        "\\s+(?<name>.+?)\\s+deals?\\s+you\\s+(?<amount>\\d+)\\s+points?\\s+of\\s+damage\\." +
        "\\s+If\\s+the\\s+cost\\s+of\\s+the\\s+Forward\\s+is\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+" +
        "the\\s+damage\\s+you\\s+have\\s+received,?\\s+break\\s+it\\.?"
    );
    /**
     * Matches "Choose 1 Forward other than [CardName]. Until the end of the turn,
     * [CardName] and the chosen Forward lose power of any value less than [CardName]'s power.
     * (Units must be 1000.)"
     * Groups: {@code card} — the named card (must match in all three positions).
     */
    static final Pattern CHOOSE_FORWARD_SHARED_POWER_LOSS_PATTERN = Pattern.compile(
        "(?i)^Choose\\s+1\\s+Forward\\s+other\\s+than\\s+(?<card>[^.]+?)\\." +
        "\\s+Until\\s+the\\s+end\\s+of\\s+(?:the\\s+)?turn,?\\s+" +
        "(?<card2>[^.]+?)\\s+and\\s+the\\s+chosen\\s+Forward\\s+lose\\s+power\\s+of\\s+any\\s+value\\s+" +
        "less\\s+than\\s+(?<card3>[^.']+?)'s?\\s+power\\.?" +
        "(?:\\s*\\(Units?\\s+must\\s+be\\s+1000\\.?\\))?"
    );
    /**
     * Normalises "Element Type or Element Type" → "Element or Element Type" so that
     * CHOOSE_CHARACTER_PATTERN's element group can capture both elements.
     * E.g. "Light Character or Dark Character" → "Light or Dark Character".
     */
    static final Pattern ELEM_TYPE_OR_ELEM_TYPE = Pattern.compile(
        "(?i)(Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+(Forwards?|Backups?|Monsters?|Characters?)" +
        "\\s+or\\s+(Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+\\2"
    );
    /**
     * The "and/or" form of {@link #ELEM_TYPE_OR_ELEM_TYPE}, only as the subject of a choose —
     * 27-113R Firion's "choose up to 3 Fire Backups and/or Wind Backups". For which cards may be
     * chosen it reads as "or". Anchored to the choose because a count reads "and/or" itself:
     * 27-114R Robel-Akbel's "5 or more Fire Backups and/or Earth Backups" stopped parsing when the
     * general rewrite took it. Replace with {@code "$1$2 or $4 $3"}.
     */
    static final Pattern CHOOSE_ELEM_TYPE_ANDOR_ELEM_TYPE = Pattern.compile(
        "(?i)(\\bchoose\\s+(?:up\\s+to\\s+)?\\d+\\s+)(Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+" +
        "(Forwards?|Backups?|Monsters?|Characters?)\\s+and/or\\s+(Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+\\3"
    );
    /** Matches {@code [Job (name)]} bracket notation; group 1 is the job name. */
    static final Pattern JOB_BRACKET_PATTERN = Pattern.compile(
        "(?i)\\[Job\\s+\\(([^)]+)\\)\\]"
    );
    /** Matches {@code [Card Name (name)]} bracket notation; group 1 is the card name. */
    static final Pattern CARD_NAME_BRACKET_PATTERN = Pattern.compile(
        "(?i)\\[Card\\s+Name\\s+\\(([^)]+)\\)\\]"
    );
    /** Matches one {@code Job name Forward(s)} segment in the written job-filter form; group 1 is the job name. */
    static final Pattern JOB_WRITTEN_SEGMENT = Pattern.compile(
        "(?i)Job\\s+(.+?)\\s+Forwards?"
    );
    /**
     * The card type a written job phrase ends on — the {@code Backups} of "Job Class Zero Cadet
     * Backups" (Queen 25-037H). Group 1 is the type word.
     *
     * <p>The counterpart to {@link #JOB_WRITTEN_SEGMENT}, which reads the Forward spelling only.
     * Anchored at the end so it takes the phrase's own type word rather than one belonging to a
     * later clause, and left out of {@code JOB_WRITTEN_SEGMENT} itself because that pattern's job
     * name is captured lazily against the type word that follows it.
     */
    static final Pattern JOB_PHRASE_TRAILING_TYPE = Pattern.compile(
        "(?i)\\s+(Forwards?|Backups?|Monsters?|Characters?)$"
    );

    // =========================================================================================
    // Cancelling and redirecting entries on the stack
    // =========================================================================================
    /** Matches "Cancel its effect." — used to counter a Summon on the stack. */
    static final Pattern FOLLOWUP_CANCEL_EFFECT = Pattern.compile(
        "(?i)Cancel\\s+its\\s+effect\\.?"
    );
    /** Matches Y'shtola-style "Choose 1 Summon or auto-ability. Cancel its effect." */
    static final Pattern STANDALONE_CANCEL_STACK_ENTRY_PATTERN = Pattern.compile(
        "(?i)Choose\\s+1\\s+Summon\\s+or\\s+auto-ability\\.\\s+Cancel\\s+its\\s+effect\\.?"
    );
    /**
     * Matches "Choose 1 Summon [or ability] targeting/choosing a Character/Forward/Backup you
     * control. Cancel its effect."
     *
     * <p>Group {@code type} is what one of the entry's targets has to be
     * ({@link ActionResolver#cancelChoosingOwnType}). Group {@code orability} is present when
     * non-Summon abilities are eligible too (Y'shtola 10-063C); absent, only Summons are.
     */
    static final Pattern CANCEL_SUMMON_TARGETING_MY_CHARACTER = Pattern.compile(
        "(?i)Choose\\s+1\\s+Summon(?<orability>\\s+or\\s+ability)?\\s+(?:targeting|choosing)\\s+an?\\s+" +
        "(?<type>Character|Forward|Backup)\\s+you\\s+control\\.\\s+Cancel\\s+its\\s+effect\\.?"
    );
    /**
     * Matches the general "Choose 1 [ability type(s)] [optional target filter]. Cancel its effect."
     * family.  Handles any combination of auto-ability / action ability / special ability / ability
     * (two types joined by " or " also accepted).  An optional "that is choosing [filter]" clause is
     * captured as group {@code tgtFilter}. Its "only 1 [Category N] Forward you control"
     * ({@link #CHOOSING_ONLY_ONE_OWN_FORWARD}), "a [Card Name|Job|Category …] you control"
     * ({@link #CHOOSING_OWN_MATCHING}) and "a Forward you control" ({@link #CHOOSING_OWN_TYPE})
     * forms are enforced in full; any other wording only narrows the cancel to entries choosing
     * something of the canceller's, and "that has only one target" not at all.
     * Group {@code types} — the raw ability-type string (e.g. "auto-ability", "special ability or auto ability").
     */
    static final Pattern CANCEL_ABILITY_ON_STACK = Pattern.compile(
        "(?i)Choose\\s+1\\s+" +
        "(?<types>(?:auto[- ]ability|action\\s+ability|special\\s+ability|ability)" +
        "(?:\\s+or\\s+(?:auto[- ]ability|action\\s+ability|special\\s+ability))?)" +
        "(?:\\s+that\\s+(?:is\\s+)?choosing\\s+(?<tgtFilter>[^.]+?))?" +
        "(?:\\s+that\\s+has\\s+only\\s+one\\s+target)?" +
        "\\.\\s*Cancel\\s+its\\s+effect[.!]?"
    );
    /**
     * Matches 30-076L Cloud's Punisher Mode: "Choose 1 of your opponent's abilities that is
     * choosing Cloud. Cancel its effect. Cloud deals your opponent 1 point of damage."
     *
     * <p>Not a {@link #CANCEL_ABILITY_ON_STACK}: "of your opponent's abilities" stands where that
     * pattern wants the ability type, and the card the entry must be choosing is the source itself
     * rather than one its controller controls. Anchored end to end, so the cancel and what follows
     * it are claimed together or not at all.
     * <ul>
     *   <li>Group {@code self} — the card the cancelled ability must be choosing; the source's own name</li>
     *   <li>Group {@code rest} — the effect after the cancel, absent when there is none</li>
     * </ul>
     */
    static final Pattern CANCEL_OPPONENT_ABILITY_CHOOSING_SELF = Pattern.compile(
        "(?i)^Choose\\s+1\\s+of\\s+your\\s+opponent's\\s+abilities\\s+that\\s+(?:is|are)\\s+choosing\\s+" +
        "(?<self>[^.]+?)\\.\\s*Cancel\\s+its\\s+effect\\.(?:\\s+(?<rest>\\S.*?))?\\s*$"
    );
    /**
     * The {@code tgtFilter} of {@link #CANCEL_ABILITY_ON_STACK} when it reads "only 1 [Category N]
     * Forward you control" — 24-003H Cyan (Category VI), 25-110R Aerith (Category VII) and 26-110R
     * Sylvestre (any Forward). Matched against the whole group. Group {@code category}, absent for
     * Sylvestre.
     */
    static final Pattern CHOOSING_ONLY_ONE_OWN_FORWARD = Pattern.compile(
        "(?i)only\\s+1\\s+(?:Category\\s+(?<category>[^\\s.]+)\\s+)?Forward\\s+you\\s+control"
    );
    /**
     * The {@code tgtFilter} of {@link #CANCEL_ABILITY_ON_STACK} when it names cards rather than a
     * card type: "a Card Name Noctis or Job Retainer you control" (27-055R Ignis). Group
     * {@code filter} is read by {@code ownForwardUnionFilter}. "a Forward you control" (17-123L
     * Minwu) is not this shape but {@link #CHOOSING_OWN_TYPE}'s.
     */
    static final Pattern CHOOSING_OWN_MATCHING = Pattern.compile(
        "(?i)^an?\\s+(?<filter>(?:Card\\s+Name|Job|Category)\\s+.+?)\\s+you\\s+control$"
    );
    /** The {@code tgtFilter} of {@link #CANCEL_ABILITY_ON_STACK} when it names only a card type: "a Forward you control". */
    static final Pattern CHOOSING_OWN_TYPE = Pattern.compile(
        "(?i)^an?\\s+(?<type>Character|Forward|Backup|Monster)\\s+you\\s+control$"
    );
    /**
     * The opening choice of a Summon waiting on the Stack that a "Cancel its effect." follows: any
     * Summon (1-053C Summoner), or one within {@code cost} {@code cmp} (4-136C Summoner, 8-088C
     * Layle).
     */
    static final Pattern CHOOSE_STACK_SUMMON = Pattern.compile(
        "(?i)^Choose\\s+1\\s+Summon(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+(?<cmp>less|more))?\\."
    );
    /**
     * Matches "choose 1 auto-ability triggered from [your opponent's] [type] [of cost N or
     * less/more]. [Self] triggers the same auto-ability." — Gogo 27-099H.
     *
     * <p>The copy of the cancel family rather than a member of it: everything else that reads the
     * Stack takes an entry away, and this one adds a second copy of it. Gogo has Back Attack and
     * can only be cast on the opponent's turn, which is what puts something on the Stack for him
     * to find.
     *
     * <p>Unlike {@link #CANCEL_ABILITY_ON_STACK}, whose "triggered from a Forward" qualifier is
     * captured and not enforced, the controller and cost here are enforced: a cancel that is
     * broader than the card says only ever declines to fire, where a copy that is broader hands
     * its controller an ability the card never offered.
     * Groups: {@code opponents}, {@code type}, {@code cost}, {@code cmp}, {@code name}.
     */
    static final Pattern COPY_CHOSEN_AUTO_ABILITY_ON_STACK = Pattern.compile(
        "(?i)choose\\s+1\\s+auto[- ]ability\\s+triggered\\s+from\\s+" +
        "(?<opponents>your\\s+opponent's\\s+)?(?:an?\\s+)?" +
        "(?<type>Forward|Backup|Monster|Character)" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+(?<cmp>less|more))?[.!]\\s*" +
        "(?<name>.+?)\\s+triggers\\s+the\\s+same\\s+auto[- ]ability[.!]?"
    );

    /**
     * Matches "Choose 1 auto-ability triggered from [your opponent's] [a] [type] [of cost N or
     * less/more]. Cancel its effect." — 27-048R Seven (a Forward of cost 5 or less) and 16-058R
     * Fina (any Forward), and 18-096C Leviathan.
     *
     * <p>Leviathan's paid branch adds "Return that Forward to its owner's hand." once
     * {@link ActionResolver#applyExtraCostPaid} has lifted it out of its "If you paid the extra
     * cost and that Forward is on the field" clause — group {@code returnit}. "That Forward" is the
     * card the cancelled ability was triggered from, so it is read in the same pattern: alone, the
     * sentence has no Forward to point at, and {@code tryParseReturnNamedToHand} used to take the
     * whole text and look for a card called "that Forward", dropping the cancel with it.
     *
     * <p>The cancel twin of {@link #COPY_CHOSEN_AUTO_ABILITY_ON_STACK}, and enforced like it.
     * {@link #CANCEL_ABILITY_ON_STACK} has no room for "triggered from" between its type and its
     * period, so these fell to the compound fallback, which read "Cancel its effect." alone —
     * cancelling with nothing chosen — and now refuses to.
     * Groups: {@code opponents}, {@code type}, {@code cost}, {@code cmp}, {@code returnit}.
     */
    static final Pattern CANCEL_AUTO_ABILITY_TRIGGERED_FROM = Pattern.compile(
        "(?i)^Choose\\s+1\\s+auto[- ]ability\\s+triggered\\s+from\\s+" +
        "(?<opponents>your\\s+opponent's\\s+)?(?:an?\\s+)?" +
        "(?<type>Forward|Backup|Monster|Character)" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+(?<cmp>less|more))?[.!]\\s*" +
        "Cancel\\s+its\\s+effect[.!]?" +
        "(?<returnit>\\s*Return\\s+that\\s+(?:Forward|Backup|Monster|Character)\\s+to\\s+its\\s+" +
        "owner's\\s+hand[.!]?)?" +
        // A trailing usage restriction is ActionAbility's to enforce, not part of the effect —
        // Fina's "You can only use this ability if you control 4 or more Wind Backups and …".
        "(?:\\s*You\\s+can\\s+only\\s+use\\s+this\\s+ability\\b[^.!]*[.!]?)?\\s*$"
    );
    /**
     * Matches "Choose 1 auto-ability triggered from [your opponent's] [a] [type] [of cost N or
     * less/more]. Put that [type] into the Break Zone. [effect]" — 25-088H Famfrit, the Darkening
     * Cloud. The opening is {@link #CANCEL_AUTO_ABILITY_TRIGGERED_FROM}'s, groups and all, so the
     * two share one filter; the ability is chosen, not cancelled.
     * Groups: {@code opponents}, {@code type}, {@code cost}, {@code cmp}, {@code rest}.
     */
    static final Pattern CHOSEN_AUTO_ABILITY_SOURCE_TO_BREAK_ZONE = Pattern.compile(
        "(?i)^Choose\\s+1\\s+auto[- ]ability\\s+triggered\\s+from\\s+" +
        "(?<opponents>your\\s+opponent's\\s+)?(?:an?\\s+)?" +
        "(?<type>Forward|Backup|Monster|Character)" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+(?<cmp>less|more))?[.!]\\s*" +
        "Put\\s+that\\s+(?:Forward|Backup|Monster|Character)\\s+into\\s+the\\s+Break\\s+Zone[.!]?" +
        "\\s*(?<rest>.*)$"
    );
    /**
     * Matches "When [Self] is put from the field into the Break Zone during this turn, return
     * [Self] to the field [dull]. [It gains +N power until the end of the turn.]" — 3-082R
     * Scarmiglione's action ability, a trigger that lasts for the turn it was used.
     *
     * <p>Both sentences in one pattern: the second one's "It" is the card the first returns, and
     * read alone it would boost the card as the ability resolves, before anything has broken.
     * Groups: {@code event} — the trigger without its duration; {@code effect} — what the trigger
     * does; {@code name}, {@code name2} — both the source's own name; {@code dull};
     * {@code amount} — the boost, when printed.
     */
    static final Pattern DELAYED_RETURN_SELF_FROM_BREAK_ZONE = Pattern.compile(
        "(?i)^(?<event>When\\s+(?<name>.+?)\\s+is\\s+put\\s+from\\s+the\\s+field\\s+into\\s+the\\s+Break\\s+Zone)\\s+" +
        "during\\s+this\\s+turn,\\s*(?<effect>return\\s+(?<name2>.+?)\\s+to\\s+the\\s+field(?<dull>\\s+dull)?[.!]" +
        "(?:\\s*It\\s+gains\\s+\\+(?<amount>\\d+)\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?)?)\\s*$"
    );

    /**
     * The plural sibling of {@link #CANCEL_ABILITY_ON_STACK}: "Choose any number of [types].
     * Cancel their effects." — Jecht 14-108H's Jecht Block, whose list spans Summons and all three
     * kinds of ability, and Shelke 16-029R's Countertek, whose list is auto-abilities alone.
     *
     * <p>Group {@code types} is the raw list, comma- and "or"-separated. It is captured loosely and
     * validated term by term in the parser rather than enumerated here, so the pattern cannot claim
     * a "Choose any number of Forwards. …" text on the strength of its opening words alone.
     */
    static final Pattern CANCEL_ANY_NUMBER_ABILITIES_ON_STACK = Pattern.compile(
        "(?i)^Choose\\s+any\\s+number\\s+of\\s+(?<types>[^.!]+?)[.!]\\s*" +
        "Cancel\\s+their\\s+effects?[.!]?$");
    /** One entry of {@link #CANCEL_ANY_NUMBER_ABILITIES_ON_STACK}'s type list. */
    static final Pattern CANCELLABLE_ENTRY_TYPE = Pattern.compile(
        "(?i)^(?:Summons?|auto[- ]abilit(?:y|ies)|action\\s+abilit(?:y|ies)"
        + "|special\\s+abilit(?:y|ies)|abilit(?:y|ies))$");
    /**
     * Matches Faris 21-114L: "Choose 1 Summon or ability that is choosing only [Self].
     * You may choose another [Element] Forward you control to become the new target
     * (The newly chosen Forward must be a valid choice)."
     *
     * <p>Group {@code self} — the card the entry must be choosing, always the source's own name;
     * {@code newelem} — the Element the replacement Forward must be.
     *
     * <p>Distinct from {@link #REDIRECT_SINGLE_TARGET_TO_CHOSEN} (Aemo 11-109R), whose
     * eligibility is "has only one target" with no restriction on what that target is, and whose
     * replacement is any Character rather than one of your own Forwards of a named Element.
     */
    static final Pattern REDIRECT_CHOOSING_ONLY_SELF = Pattern.compile(
        "(?i)Choose\\s+1\\s+Summon(?:\\s+or\\s+ability)?\\s+that\\s+is\\s+choosing\\s+only\\s+" +
        "(?<self>[^.]+?)\\.\\s*" +
        "You\\s+may\\s+choose\\s+another\\s+" +
        "(?<newelem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Forward\\s+you\\s+control" +
        "\\s+to\\s+become\\s+the\\s+new\\s+target(?:\\s*\\([^)]*\\))?[.!]?"
    );
    /**
     * Matches Edge 15-045H: "Choose 1 Summon or ability that is choosing only 1 [Element] Forward
     * you control. The Summon or ability is now choosing [Self] instead, if possible."
     *
     * <p>Group {@code elem} — the Element the currently chosen Forward must be; {@code newtarget}
     * — the card the entry is redirected onto, always the source's own name.
     *
     * <p>Kept separate from {@link #REDIRECT_ON_FIELD_TO_SELF} (Calbrena 20-024H) even though the
     * second sentence is identical: the eligibility clauses select genuinely different pools, and
     * folding both into one alternation would put two optional Element captures in a pattern
     * where exactly one must be present.
     */
    static final Pattern REDIRECT_MY_FORWARD_TO_SELF = Pattern.compile(
        "(?i)Choose\\s+1\\s+Summon(?:\\s+or\\s+ability)?\\s+that\\s+is\\s+choosing\\s+only\\s+1\\s+" +
        "(?<elem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Forward\\s+you\\s+control\\.\\s*" +
        "The\\s+Summon\\s+or\\s+ability\\s+is\\s+now\\s+choosing\\s+(?<newtarget>[^.,]+?)" +
        "\\s+instead(?:,\\s*if\\s+possible)?[.!]?"
    );
    /**
     * Matches Calbrena 20-024H's enters-field trigger: "choose 1 ability that is choosing only 1
     * Character either player controls. The ability is now choosing [Self] instead, if possible."
     *
     * <p>Group {@code newtarget} — the card the entry is redirected onto, always the source.
     * Unanchored at the front because an auto-ability's effect text arrives with its trigger
     * clause already stripped, leaving a lower-case "choose".
     */
    static final Pattern REDIRECT_ON_FIELD_TO_SELF = Pattern.compile(
        "(?i)choose\\s+1\\s+(?:auto[- ]|action\\s+|special\\s+)?ability\\s+that\\s+is\\s+choosing\\s+" +
        "only\\s+1\\s+Character\\s+either\\s+player\\s+controls\\.\\s*" +
        "The\\s+ability\\s+is\\s+now\\s+choosing\\s+(?<newtarget>[^.,]+?)" +
        "\\s+instead(?:,\\s*if\\s+possible)?[.!]?"
    );
    /**
     * Matches the two "you pick the replacement freely" members of the redirect family:
     * Aemo 11-109R ("Choose 1 auto-ability or action ability that has only one target. You may
     * choose another target…") and Wicked Mask 20-038H ("choose 1 Summon that is choosing only 1
     * Character in any zone. You may choose another Character…").
     *
     * <p>Group {@code types} — the entry type(s) the effect may touch, which is the only thing
     * separating the two: Aemo is abilities-only, Wicked Mask is Summons-only. The differing
     * eligibility clauses ("has only one target" vs "is choosing only 1 Character in any zone")
     * mean the same thing once targets are stored per entry, so they share one alternation.
     */
    static final Pattern REDIRECT_SINGLE_TARGET_TO_CHOSEN = Pattern.compile(
        "(?i)choose\\s+1\\s+" +
        "(?<types>(?:Summon|auto[- ]ability|action\\s+ability|special\\s+ability|ability)" +
        "(?:\\s+or\\s+(?:auto[- ]ability|action\\s+ability|special\\s+ability|ability))?)" +
        "\\s+that\\s+(?:has\\s+only\\s+one\\s+target" +
            "|is\\s+choosing\\s+only\\s+1\\s+Character\\s+in\\s+any\\s+zone)\\.\\s*" +
        "You\\s+may\\s+choose\\s+another\\s+(?:target|Character)\\s+to\\s+become\\s+the\\s+new\\s+target" +
        "(?:\\s*\\([^)]*\\))?[.!]?"
    );
    /**
     * Matches the "Choose 1 [Summon/ability type(s)] [optional 'opponent's']. If your opponent
     * doesn't pay 《N》, cancel its effect." family — a conditional cancel gated on an unpaid CP cost
     * (Dull's active/action-ability cost form). Opus 30 prints the same effect as "Your opponent
     * pays 《N》 or cancel its effect." (30-027C Celes): the same payer, and the same choice to pay or
     * let it be cancelled. Group {@code opponents} — present when the target must belong to the
     * opponent (e.g. "opponent's auto-ability"). Group {@code types} — same vocabulary as
     * {@link #CANCEL_ABILITY_ON_STACK} plus {@code Summon}. Group {@code cost}, or {@code paycost}
     * in the newer wording — the CP amount that must be paid in full to prevent the cancellation;
     * read through {@link ActionResolverCost#cancelUnlessPayCost}.
     */
    static final Pattern CANCEL_STACK_ENTRY_UNLESS_PAY = Pattern.compile(
        "(?i)Choose\\s+(?:1\\s+|an?\\s+)?" +
        "(?<opponents>opponent's\\s+)?" +
        "(?<types>(?:Summon|auto[- ]ability|action\\s+ability|special\\s+ability|ability)" +
        "(?:\\s+or\\s+(?:Summon|auto[- ]ability|action\\s+ability|special\\s+ability))?)" +
        "(?:\\s+that\\s+(?:is\\s+)?choosing\\s+(?<tgtFilter>[^.]+?))?" +
        "\\.\\s*(?:If\\s+your\\s+opponent\\s+doesn'?t\\s+pay\\s*《\\s*(?<cost>\\d+)\\s*》,?\\s*" +
        "|Your\\s+opponent\\s+pays\\s*《\\s*(?<paycost>\\d+)\\s*》\\s+or\\s+)" +
        "cancel\\s+its\\s+effect[.!]?"
    );
    /**
     * Matches the standalone "If your opponent doesn't pay 《N》[ or 《C》…], cancel its/their effect(s)."
     * clause used as the body of a "chosen by opponent's Summons or abilities" auto-ability — the
     * target is implicit (whatever triggered the reactive ability), so there is no leading
     * "Choose 1..." clause. Group {@code cost} — the CP amount that must be paid in full. Group
     * {@code crystal} — the optional Crystal alternative (one 《C》 per Crystal, e.g. Zeromus's
     * "pay 《4》 or 《C》"); when present the opponent may instead pay that many Crystals.
     */
    static final Pattern CANCEL_CHOSEN_TARGET_UNLESS_PAY = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+doesn'?t\\s+pay\\s*《\\s*(?<cost>\\d+)\\s*》" +
        "(?:\\s+or\\s+(?<crystal>(?:《\\s*C\\s*》)+))?,?\\s*" +
        "cancel\\s+(?:its|their)\\s+effects?[.!]?$"
    );
    /**
     * Matches the reversed-clause-order variant of {@link #CANCEL_CHOSEN_TARGET_UNLESS_PAY}: "its/their
     * effect(s) is/are cancelled if your opponent doesn't pay 《N》." (e.g. White Tiger l'Cie Qun'mi's
     * "First Strike[[br]] When 1 or more Forwards you control are chosen by your opponent's Summon,
     * its effect is cancelled if your opponent doesn't pay 《3》.").
     */
    static final Pattern CANCEL_CHOSEN_TARGET_UNLESS_PAY_REVERSED = Pattern.compile(
        "(?i)^(?:its|their)\\s+effects?\\s+(?:is|are)\\s+cancelled\\s+if\\s+your\\s+opponent\\s+" +
        "doesn'?t\\s+pay\\s*《\\s*(?<cost>\\d+)\\s*》[.!]?$"
    );
    /**
     * Discard-cost sibling of {@link #CANCEL_CHOSEN_TARGET_UNLESS_PAY}: "If your opponent doesn't
     * discard N card(s), cancel its/their effect(s)." (e.g. Kuja, Charlotte). Same implicit-target
     * cancel mechanic, but the opponent must discard from hand instead of paying CP to prevent it.
     * Group {@code count} — the number of cards that must be discarded in full.
     */
    static final Pattern CANCEL_CHOSEN_TARGET_UNLESS_DISCARD = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+doesn'?t\\s+discard\\s+(?<count>\\d+)\\s+cards?,?\\s*" +
        "cancel\\s+(?:its|their)\\s+effects?[.!]?$"
    );
    /**
     * Matches a bare "Cancel its/their effect(s)." — the consequent of a reactive "chosen by opponent's
     * Summons or abilities" auto-ability whose cost was already paid upstream (e.g. Phantasmal Girl's
     * "you may pay 《2》. When you do so, cancel their effects.", or Regis/Tama/Yuna's "…put/discard…,
     * cancel its effect."). Since the paying/cost step is handled before this sub-effect runs, this
     * unconditionally cancels the in-progress selection. Anchored to the whole string so it never
     * matches the "Choose 1 Summon…" stack-cancel forms.
     */
    static final Pattern CANCEL_CHOSEN_TARGET_BARE = Pattern.compile(
        "(?i)^Cancel\\s+(?:its|their)\\s+effects?[.!]?$"
    );
    /**
     * Matches a bare "Cancel the Summon's effect." — the sub-effect half of Clione 4-125C's "put
     * Clione into the Break Zone. If you do so, cancel the Summon's effect."
     *
     * <p>Named rather than pronominal, which is what separates it from
     * {@link #CANCEL_CHOSEN_TARGET_BARE}: that one answers a selection in progress, while this names
     * the Summon whose casting triggered the ability. The Summon is still on the Stack, one entry
     * below the trigger, so nothing is chosen — see {@link GameContext#cancelTriggeringSummon}.
     *
     * <p>{@code AutoAbilityTriggers.executePutSelfIntoBzIfDoSoAutoAbility} splits the sentence and
     * parses this half on its own, so the whole two-sentence text never needs a parser of its own.
     */
    static final Pattern CANCEL_TRIGGERING_SUMMON = Pattern.compile(
        "(?i)^Cancel\\s+the\\s+Summon'?s\\s+effect[.!]?$"
    );
    /**
     * Standalone "If your opponent doesn't pay 《N》, [target action]." — the body of a reactive
     * auto-ability (e.g. Remedi: "…if your opponent doesn't pay 《2》, break it.") whose target is
     * supplied via {@link GameContext#consumePreloadedTargets()} (the entering card). The opponent
     * may pay {@code cost} in full to prevent it; otherwise the action ("break it", "dull it",
     * "Freeze it", …) runs against the preloaded target(s) — parsed by {@link #parseTargetAction}.
     * Groups: {@code cost} — CP amount; {@code effect} — the target action text.
     */
    static final Pattern IF_OPP_NOT_PAY_ACTION = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+doesn'?t\\s+pay\\s+《\\s*(?<cost>\\d+)\\s*》,?\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * "If your opponent doesn't pay 《N》, [Self] cannot be broken this turn." — 4-024R Llednar,
     * the payoff of both his triggers.
     *
     * <p>The sibling of {@link #IF_OPP_NOT_PAY_ACTION}, and not a case of it: that one's payoff
     * goes through {@code parseTargetAction} against the targets the trigger preloaded, and this
     * sentence has neither. Llednar's trigger is his own combat, and the shield lands on the
     * printing card — which is why it is read here and given to {@code shieldSourceForward}.
     *
     * <p>{@code name} is checked against the source by the parser rather than spelled into the
     * pattern, the guard every self-naming clause in this file carries: a sentence naming some
     * other card is left unread instead of shielding the wrong Forward.
     */
    static final Pattern IF_OPP_NOT_PAY_SOURCE_CANNOT_BE_BROKEN = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+doesn'?t\\s+pay\\s+《\\s*(?<cost>\\d+)\\s*》,?\\s+" +
        "(?<name>.+?)\\s+cannot\\s+be\\s+broken\\s+this\\s+turn[.!]?$"
    );
    /**
     * Banon: "Reveal the top card of your deck. If it is a [Type], cancel all effects choosing [Name]."
     * Reveals (peeks) the top card of the controller's deck; if it is of the captured {@code type},
     * the in-progress selection is cancelled. Group {@code type} — Forward / Backup / Monster / Summon.
     */
    /**
     * "Reveal the top card of your deck. If it is a [Type], add it to your hand. If it is not a
     * [Type], put it at the top or bottom of your deck." — 16-115H Sarah (MOBIUS)'s crystal payoff.
     *
     * <p>Both halves must name the same type; the back-reference is what enforces it, so a text
     * that keeps one type and misses on another declines rather than resolving as this one.
     * Group {@code type} — Forward / Backup / Monster / Summon.
     */
    static final Pattern REVEAL_TOP_TO_HAND_IF_TYPE_ELSE_TOP_OR_BOTTOM = Pattern.compile(
        "(?i)^Reveal\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "If\\s+it\\s+is\\s+an?\\s+(?<type>Forward|Backup|Monster|Summon),\\s+" +
        "add\\s+it\\s+to\\s+your\\s+hand[.!]?\\s+" +
        "If\\s+it\\s+is\\s+not\\s+an?\\s+\\k<type>,\\s+" +
        "put\\s+it\\s+at\\s+the\\s+top\\s+or\\s+bottom\\s+of\\s+your\\s+deck[.!]?\\s*$");
    static final Pattern CANCEL_CHOSEN_REVEAL_TOP_IF_TYPE = Pattern.compile(
        "(?i)^Reveal\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "If\\s+it\\s+is\\s+an?\\s+(?<type>Forward|Backup|Monster|Summon)s?,\\s*" +
        "cancel\\s+all\\s+effects?\\s+choosing\\s+.+?[.!]?$"
    );
    /**
     * Siren (V): "Put the top card of your deck into the Break Zone. If the card put into the Break
     * Zone is not a [Type], cancel its/their effect(s)." Mills the top card of the controller's deck;
     * if that card is NOT of the captured {@code type}, the in-progress selection is cancelled.
     * Group {@code type} — Forward / Backup / Monster / Summon.
     */
    static final Pattern CANCEL_CHOSEN_MILL_TOP_IF_NOT_TYPE = Pattern.compile(
        "(?i)^Put\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck\\s+into\\s+the\\s+Break\\s+Zone[.!]?\\s+" +
        "If\\s+the\\s+card\\s+put\\s+into\\s+the\\s+Break\\s+Zone\\s+is\\s+not\\s+an?\\s+" +
        "(?<type>Forward|Backup|Monster|Summon)s?,\\s*cancel\\s+(?:its|their)\\s+effects?[.!]?$"
    );
    /**
     * Colkhab 18-041C: "Each player puts the top card of their deck into the Break Zone. If both
     * cards are of the same card type, cancel its/their effect(s)." The two-sided sibling of
     * {@link #CANCEL_CHOSEN_MILL_TOP_IF_NOT_TYPE} — both players mill, and the comparison is between
     * the two milled cards rather than against a printed type, so the pattern captures no type at all.
     */
    static final Pattern CANCEL_CHOSEN_MILL_BOTH_IF_SAME_TYPE = Pattern.compile(
        "(?i)^Each\\s+player\\s+puts\\s+the\\s+top\\s+card\\s+of\\s+their\\s+decks?\\s+into\\s+the\\s+" +
        "Break\\s+Zone[.!]?\\s+If\\s+both\\s+cards\\s+are\\s+of\\s+the\\s+same\\s+card\\s+type,\\s*" +
        "cancel\\s+(?:its|their)\\s+effects?[.!]?$"
    );
    /**
     * Matches "Choose 1 auto-ability. Cancel its effect. If the cancelled auto-ability triggered
     * from a Forward, deal that Forward N damage."
     * Group {@code amount} — damage to deal if the source was a Forward.
     */
    static final Pattern CANCEL_AUTO_ABILITY_DAMAGE_IF_FORWARD = Pattern.compile(
        "(?i)^Choose\\s+1\\s+auto-ability\\.\\s+Cancel\\s+its\\s+effect\\.\\s+" +
        // 12-002H prints "If that auto-ability", its Re-001H reprint "If the cancelled auto-ability".
        "If\\s+(?:the\\s+cancelled|that)\\s+auto-ability\\s+triggered\\s+from\\s+a\\s+Forward,\\s+" +
        "deal\\s+that\\s+Forward\\s+(?<amount>\\d+)\\s+damage\\.?\\s*$"
    );

    // =========================================================================================
    // Damage followups
    // =========================================================================================
    /**
     * Matches "Deal it/them [and CardName] N damage".
     * <ul>
     *   <li>{@code also} — optional named Forward that also receives the damage</li>
     *   <li>{@code amount} — fixed damage value</li>
     * </ul>
     */
    /**
     * Matches "Deal it N damage, and deal M damage to all the other Forwards opponent controls." —
     * 4-145H Cloud's Blade Beam and 3-022H Machina, a single blow plus a splash over the rest of
     * the opponent's row.
     *
     * <p>Must be checked before {@link #FOLLOWUP_DAMAGE}, which is read with find() and matches the
     * first clause on its own: that is what claimed both cards, dealing the 8000 and silently
     * dropping the 4000. The two clauses are joined by a comma rather than a full stop, so the
     * choose chain's sentence split never separated them either and there was no secondary for the
     * splash to be parsed as.
     *
     * <p>Groups: {@code amount} — dealt to the chosen Forward; {@code splash} — dealt to each of
     * the others.
     */
    static final Pattern FOLLOWUP_DAMAGE_AND_SPLASH_OTHER_OPP_FORWARDS = Pattern.compile(
        "(?i)^Deal\\s+(?:it|them)\\s+(?<amount>\\d+)\\s+damage,?\\s+and\\s+deal\\s+(?<splash>\\d+)\\s+" +
        "damage\\s+to\\s+all\\s+the\\s+other\\s+Forwards\\s+(?:your\\s+)?opponent\\s+controls[.!]?$"
    );
    /**
     * The "spare one, hit the rest" followup of an opponent-selects effect: "Deal N damage to all
     * the other Forwards opponent controls." — 13-080C Marach.
     *
     * <p>Sibling of {@link #FOLLOWUP_DAMAGE_AND_SPLASH_OTHER_OPP_FORWARDS} and read the same way,
     * but the two are not interchangeable: there the chosen Forward is the one that takes the blow
     * and the splash is a bonus, here the selected Forward is the only one that <em>escapes</em>.
     * The selection is also made by the opponent rather than by the ability's controller, which is
     * why this lives with the opponent-selects followups rather than the choose ones.
     *
     * <p>Group {@code splash} — dealt to each Forward the opponent did not select.
     */
    static final Pattern OPP_SELECTS_SPLASH_OTHER_OPP_FORWARDS = Pattern.compile(
        "(?i)^Deal\\s+(?<splash>\\d+)\\s+damage\\s+to\\s+all\\s+the\\s+other\\s+Forwards\\s+" +
        "(?:your\\s+)?opponent\\s+controls[.!]?$"
    );
    /** "Dull it and Freeze it." — the whole followup to an opponent's selection (7-025H Cu Chaspel). */
    static final Pattern OPP_SELECTS_DULL_AND_FREEZE = Pattern.compile(
        "(?i)^Dull\\s+(?:it|them)\\s+and\\s+Freeze\\s+(?:it|them)[.!]?$"
    );
    /**
     * "Dull and Freeze all the other Forwards opponent controls." — 18-033R Yuna, the sibling of
     * {@link #OPP_SELECTS_SPLASH_OTHER_OPP_FORWARDS} with a different verb on the same complement.
     *
     * <p>Both follow an opponent's selection that names the one Forward left alone, which is why
     * neither can be read as a field sweep:
     * {@link #ALL_FIELD_EFFECT_PATTERN} refuses "all the other …" for exactly this reason.
     */
    static final Pattern OPP_SELECTS_DULL_FREEZE_OTHER_OPP_FORWARDS = Pattern.compile(
        "(?i)^Dull\\s+and\\s+Freeze\\s+all\\s+the\\s+other\\s+Forwards\\s+" +
        "(?:your\\s+)?opponent\\s+controls[.!]?$"
    );
    /**
     * "Deal it/them the same amount of damage." — 23-077H Azul's retaliation, the choose-a-target
     * twin of Shantotto 4-083L's board sweep.
     *
     * <p>"The same amount" is the size of the damage instance that fired the "is dealt damage"
     * trigger. The text never states it; only the event knows, and it reaches the effect as the
     * entry's {@code xValue}. An entry carrying nothing there deals no damage rather than guessing.
     *
     * <p>Must be checked before {@link #FOLLOWUP_DAMAGE}, whose amount group needs a number and so
     * simply fails here — leaving the followup unread, which is what left Azul as
     * "ChooseCharacter / ?".
     */
    static final Pattern FOLLOWUP_DAMAGE_SAME_AMOUNT = Pattern.compile(
        "(?i)^Deal\\s+(?:it|them)\\s+the\\s+same\\s+amount\\s+of\\s+damage[.!]?\\s*$"
    );
    /**
     * "Deal it damage equal to half of the received damage (round up to the nearest 1000)." —
     * 4-111H Behemoth. The received damage is the instance that fired the trigger, on the entry's
     * {@code xValue} as in {@link #FOLLOWUP_DAMAGE_SAME_AMOUNT}.
     */
    static final Pattern FOLLOWUP_DAMAGE_HALF_RECEIVED = Pattern.compile(
        "(?i)^Deal\\s+it\\s+damage\\s+equal\\s+to\\s+half\\s+of\\s+the\\s+received\\s+damage"
        + "\\s+\\(round\\s+up\\s+to\\s+the\\s+nearest\\s+1000\\)[.!]?$"
    );
    static final Pattern FOLLOWUP_DAMAGE = Pattern.compile(
        "(?i)deal\\s+(?:it|them)(?:\\s+and\\s+(?<also>.+?))?\\s+(?<amount>\\d+)\\s+damage"
    );
    /**
     * Matches Titan's unique damage clause:
     * "Deal it damage equal to the power of the Forward removed by the extra cost."
     * At runtime the damage value is read from {@link GameContext#extraCostRemovedCardPower()}.
     */
    static final Pattern FOLLOWUP_DAMAGE_EXTRA_COST_POWER = Pattern.compile(
        "(?i)deal\\s+it\\s+damage\\s+equal\\s+to\\s+the\\s+power\\s+of\\s+the\\s+Forward\\s+removed\\s+by\\s+the\\s+extra\\s+cost\\.?"
    );
    /**
     * "Deal it damage equal to the power of the Forward you revealed." — Rinoa 18-097R's Angelo
     * Cannon, whose cost reveals that Forward rather than spending it.
     *
     * <p>The twin of {@link #FOLLOWUP_DAMAGE_EXTRA_COST_POWER} in everything but where the figure
     * comes from: at runtime it is read from {@link GameContext#revealedForwardPower()} rather than
     * {@code extraCostRemovedCardPower()}. The two cannot be confused — each names its own cost.
     */
    static final Pattern FOLLOWUP_DAMAGE_REVEALED_FORWARD_POWER = Pattern.compile(
        "(?i)deal\\s+it\\s+damage\\s+equal\\s+to\\s+the\\s+power\\s+of\\s+the\\s+Forward\\s+you\\s+revealed\\.?"
    );
    /**
     * Matches Fenrir's conditional break-and-draw:
     * "If its cost is equal to the cost of the card discarded by the extra cost, break it and draw N card(s)."
     * Group: {@code draw} — number of cards to draw.
     */
    static final Pattern FOLLOWUP_IF_COST_EQUALS_DISCARD_BREAK_DRAW = Pattern.compile(
        "(?i)if\\s+its\\s+cost\\s+is\\s+equal\\s+to\\s+the\\s+cost\\s+of\\s+the\\s+card\\s+discarded\\s+by\\s+the\\s+extra\\s+cost,?\\s+break\\s+it\\s+and\\s+draw\\s+(?<draw>\\d+)\\s+cards?\\.?"
    );
    /**
     * Matches "Deal it/them N damage and M point(s) of damage to that Forward's controller."
     * Groups: {@code amount} — damage to the chosen Forward; {@code controllerdmg} — card damage dealt to its controller.
     */
    static final Pattern FOLLOWUP_DAMAGE_AND_CONTROLLER_DAMAGE = Pattern.compile(
        "(?i)deal\\s+(?:it|them)\\s+(?<amount>\\d+)\\s+damage\\s+and\\s+(?<controllerdmg>\\d+)\\s+points?\\s+of\\s+damage\\s+to\\s+that\\s+(?:Forward|Character|Monster|Backup)'?s?\\s+controller\\.?"
    );
    /**
     * Matches the "That Forward's controller discards N card(s) from (their|his/her) hand" secondary
     * clause that follows a Choose+followup primary (Physalis, Sephiroth, Hades, …). The discarder
     * is resolved at runtime from {@link GameContext#lastChosenTargets()}.
     * Group {@code count} — number of cards to discard.
     */
    static final Pattern FOLLOWUP_TARGET_CONTROLLER_DISCARDS = Pattern.compile(
        "(?i)^That\\s+Forward(?:'s|s)?\\s+controller\\s+discards?\\s+(?<count>\\d+)\\s+cards?\\s+" +
        "from\\s+(?:their|his/her|his|her)\\s+hand\\.?$"
    );
    /**
     * Matches "You may discard 1 [Card Name X | card | &lt;type&gt;] from your hand. If you do so,
     * deal it N damage. [If not, deal it M damage.]"
     * Groups: {@code cardname} or {@code cardtype} (exactly one is non-null), {@code amount}, and
     * {@code elseamount} for the declined branch.
     *
     * <p>The "If not" sentence is optional because both printings exist; 5-003C Ifrit has it, and
     * without it here the sentence fell past the whole followup chain and the card did nothing at
     * all — not even the smaller damage.
     *
     * <p>The unnamed alternative is 1-190S Bahamut Fury's "1 card", which is any card at all.
     * {@code cardtype} is spelled in the {@code CardFilters.matchesDiscardType} vocabulary so the
     * handler can pass it straight through.
     */
    /**
     * "You may discard 1 [type] [from your hand]. If you do so, dull it and Freeze it." as a whole
     * choose followup — 7-040C Yunalesca. {@code payoff} is what becomes of the chosen card, which is
     * why the sentences are read together: apart, the second has no "it" left to act on.
     */
    static final Pattern FOLLOWUP_MAY_DISCARD_TYPE_THEN = Pattern.compile(
        "(?i)^you\\s+may\\s+discard\\s+1\\s+" +
        "(?<cardtype>card|Forwards?|Backups?|Monsters?|Characters?|Summons?)" +
        "(?:\\s+from\\s+your\\s+hand)?\\.\\s+If\\s+you\\s+do\\s+so,\\s+" +
        "(?<payoff>dull\\s+it\\s+and\\s+Freeze\\s+it|break\\s+it)[.!]?$"
    );
    /** A choice of one sentence followed by {@link #FOLLOWUP_MAY_DISCARD_TYPE_THEN}: the whole of 7-040C Yunalesca's effect. */
    static final Pattern CHOOSE_THEN_MAY_DISCARD = Pattern.compile(
        "(?i)^choose\\s+[^.]+\\.\\s+" + FOLLOWUP_MAY_DISCARD_TYPE_THEN.pattern().replaceFirst("^\\(\\?i\\)\\^", "")
    );
    static final Pattern FOLLOWUP_MAY_DISCARD_NAMED_DEAL_DAMAGE = Pattern.compile(
        "(?i)^you\\s+may\\s+discard\\s+1\\s+" +
        "(?:Card\\s+Name\\s+(?<cardname>.+?)" +
        "|(?<cardtype>card|Forwards?|Backups?|Monsters?|Characters?|Summons?))" +
        "\\s+from\\s+your\\s+hand\\.\\s+" +
        "If\\s+you\\s+do\\s+so,\\s+deal\\s+it\\s+(?<amount>\\d+)\\s+damage\\.?" +
        "(?:\\s+If\\s+not,\\s+deal\\s+it\\s+(?<elseamount>\\d+)\\s+damage\\.?)?$"
    );
    /**
     * Matches "Discard 1 [card | &lt;type&gt;] from your hand. If you do so, deal it N damage."
     * as a choose followup — 11-007R Zack.
     * Groups: {@code cardtype}, {@code amount}.
     *
     * <p>The imperative sibling of {@link #FOLLOWUP_MAY_DISCARD_NAMED_DEAL_DAMAGE}, and a separate
     * pattern rather than an optional "you may" on that one because the two are different effects:
     * without "you may" the discard is an instruction, carried out whenever the player can, and
     * "If you do so" covers only being unable to. Folding them together would have handed Zack the
     * decline that his printing does not offer.
     *
     * <p>Anchored at {@code ^discard}, so it cannot take the tail of the "You may discard …"
     * spelling; the two are mutually exclusive and their call order does not matter.
     */
    static final Pattern FOLLOWUP_DISCARD_DEAL_DAMAGE = Pattern.compile(
        "(?i)^discard\\s+1\\s+" +
        "(?<cardtype>card|Forwards?|Backups?|Monsters?|Characters?|Summons?)" +
        "\\s+from\\s+your\\s+hand\\.\\s+" +
        "If\\s+you\\s+do\\s+so,\\s+deal\\s+it\\s+(?<amount>\\d+)\\s+damage\\.?$"
    );
    /**
     * Matches "If its/their power has become 0 or less by the previous effect, draw N card(s)." —
     * the payoff clause on 10-110C Cúchulainn, whose power reduction scales with the caster's hand.
     *
     * <p>Read together with the reduction it refers to rather than as a standalone secondary: by
     * the time a detached clause could look, {@code reduceTarget} has already run the 0-power rule
     * process and the Forward is in the Break Zone, so there is no power left to read.
     */
    static final Pattern FOLLOWUP_IF_POWER_BECAME_ZERO_DRAW = Pattern.compile(
        "(?i)^If\\s+(?:its|their)\\s+power\\s+(?:has\\s+)?becomes?\\s+0\\s+or\\s+less\\s+" +
        "by\\s+the\\s+previous\\s+effect,\\s+draw\\s+(?<draw>\\d+)\\s+cards?[.!]?$"
    );
    /**
     * Matches "You may search for 1 [Element] [Type] and remove it from the game. If you do so,
     * &lt;then&gt;. If not, &lt;else&gt;." where each branch acts on the Forward(s) already chosen —
     * 29-117H Ark (break, else 8000 damage) and 29-116H Madeen (remove from the game, else break).
     *
     * <p>Anchored whole, and matched against the entire followup rather than the primary half:
     * the three sentences are one effect, and the "." split hands the first of them to the generic
     * chain, where "remove it from the game" reads as removing the <em>chosen</em> Forwards. That
     * is what Ark did — it removed the opponent's Forwards from the game outright, skipping both
     * the search it is supposed to cost and the smaller "if not" outcome.
     *
     * <p>The branches are captured as text and read by {@link #CHOSEN_TARGETS_BREAK} and its
     * siblings rather than enumerated here, so an unrecognised verb fails the whole match and the
     * text falls through instead of resolving as half the card.
     */
    static final Pattern FOLLOWUP_MAY_SEARCH_RFG_THEN_ELSE = Pattern.compile(
        "(?i)^You\\s+may\\s+search\\s+for\\s+1\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+and\\s+remove\\s+it\\s+from\\s+the\\s+game\\.\\s+" +
        "If\\s+you\\s+do\\s+so,\\s+(?<thenact>[^.]+)\\.\\s+" +
        "If\\s+not,\\s+(?<elseact>[^.]+)\\.?$"
    );
    /** "break the chosen Forward(s)" — one branch verb of {@link #FOLLOWUP_MAY_SEARCH_RFG_THEN_ELSE}. */
    static final Pattern CHOSEN_TARGETS_BREAK = Pattern.compile(
        "(?i)^break\\s+the\\s+chosen\\s+(?:Forwards?|Characters?)$"
    );
    /** "remove the chosen Forward(s) from the game" — 29-116H Madeen's "if you do so" branch. */
    static final Pattern CHOSEN_TARGETS_REMOVE_FROM_GAME = Pattern.compile(
        "(?i)^remove\\s+the\\s+chosen\\s+(?:Forwards?|Characters?)\\s+from\\s+the\\s+game$"
    );
    /** "deal N damage to the chosen Forward(s)" — 29-117H Ark's "if not" branch. */
    static final Pattern CHOSEN_TARGETS_DEAL_DAMAGE = Pattern.compile(
        "(?i)^deal\\s+(?<amount>\\d+)\\s+damage\\s+to\\s+the\\s+chosen\\s+(?:Forwards?|Characters?)$"
    );
    /**
     * Matches "Deal it/them N damage. If &lt;condition&gt;, deal it/them M damage instead."
     * Groups: {@code base}, {@code cond}, {@code alt}.
     *
     * <p>Sazh 1-013H is the corpus's one printing that does not write those two sentences back to
     * back: he charges "Sazh will not activate during your next Active Phase" to each arm, so the
     * skip stands between them and again after the second, and he spells the upgraded target "that
     * Forward" where the other fifty-odd write "it". Both are admitted here rather than left to the
     * sentence split, which cut between the arms and handed the parser a 2000-damage effect with
     * the Brynhildr bonus reported as an unread tail.
     *
     * <p>The two skip clauses are optional groups, so every other printing matches exactly the text
     * it did before; they carry a name for the reader to check against the printing card, because
     * the skip is only ever charged to the card that prints it. One skip is charged whichever arm
     * runs — the card prints it twice because it prints the price on both arms, not because paying
     * it twice means anything.
     *
     * <p>Groups: {@code base}, {@code cond}, {@code alt}, and {@code skipbefore} / {@code skipafter}
     * for the names on the two skip clauses.
     */
    static final Pattern FOLLOWUP_DAMAGE_INSTEAD = Pattern.compile(
        "(?i)deal\\s+(?:it|them)\\s+(?<base>\\d+)\\s+damage\\.\\s+" +
        "(?:(?<skipbefore>[A-Za-z][^.]*?)\\s+(?:will|does)\\s+not\\s+activate\\s+during\\s+" +
        "your\\s+next\\s+Active\\s+Phase\\.\\s+)?" +
        "If\\s+(?<cond>.+?),\\s+deal\\s+(?:it|them|that\\s+(?:Forward|Character|Backup|Monster))\\s+" +
        "(?<alt>\\d+)\\s+damage\\s+instead\\.?" +
        // A second, higher tier — 8-016H Vivi's "If you control 7 or more …, deal it 10000 damage instead."
        "(?:\\s+If\\s+(?<cond2>[^.]+?),\\s+deal\\s+(?:it|them)\\s+(?<alt2>\\d+)\\s+damage\\s+instead\\.?)?" +
        "(?:\\s+(?<skipafter>[A-Za-z][^.]*?)\\s+(?:will|does)\\s+not\\s+activate\\s+during\\s+" +
        "your\\s+next\\s+Active\\s+Phase[.!]?)?"
    );
    /**
     * Matches any "P. If [name] results from an EX Burst, A instead." followup.
     * Groups: {@code primary} (text before the period), {@code alt} (alternate action text).
     * The card name before "results from an EX Burst" is intentionally not captured.
     */
    static final Pattern FOLLOWUP_INSTEAD_EXBURST = Pattern.compile(
        "(?i)(?<primary>.+?)\\.\\s+If\\s+\\S+(?:\\s+\\S+)*?\\s+results\\s+from\\s+an\\s+EX\\s+Burst,\\s+(?<alt>.+?)\\s+instead[.!]?"
    );
    /**
     * The "If [name] results from an EX Burst, &lt;alt&gt; instead." sentence on its own — located
     * rather than matched whole, so the text either side of it can be kept.
     *
     * <p>Read by {@link ActionResolver#resolveExBurstInstead}, which is about what the player is
     * shown rather than about what resolves: only one of the two readings ever happens, and naming
     * both in the log and in the stack window described a card doing something it was not about to
     * do. {@link #FOLLOWUP_INSTEAD_EXBURST} stays the parser's route, where the split into
     * {@code primary} and {@code alt} is what the two branches are built from.
     * Group: {@code alt}.
     */
    static final Pattern EX_BURST_INSTEAD_SENTENCE = Pattern.compile(
        "(?i)If\\s+\\S+(?:\\s+\\S+)*?\\s+results\\s+from\\s+an\\s+EX\\s+Burst,\\s+(?<alt>.+?)\\s+instead[.!]?"
    );
    /**
     * Matches "deal it/them damage equal to &lt;expr&gt;" where the amount is computed
     * from the game state at resolution time.  Exactly one named group will be set:
     * <ul>
     *   <li>{@code highest} — "the highest [power] Forward you control['s power]"</li>
     *   <li>{@code halfcard}     — card name in "half of &lt;name&gt;'s power [(round up/down…)]"</li>
     *   <li>{@code halfrounding} — "up" or "down" when an explicit rounding clause is present (absent = round down, matching legacy behaviour)</li>
     *   <li>{@code itspower} — "its/their power [minus &lt;minus&gt;]"</li>
     *   <li>{@code card}     — card name in "&lt;name&gt;'s power"</li>
     * </ul>
     * Group {@code minus} is set alongside {@code itspower} when a subtraction is present.
     *
     * <p>"deal each of them damage …" is the same effect distributed over a multi-target choose
     * (11-037L Barthandelus, the only card in the corpus wording it that way); every branch below
     * already applies its amount per selected target, and {@code itspower} recomputes the power
     * for each, so the plural reading needs nothing beyond the subject alternation.
     */
    static final Pattern FOLLOWUP_DAMAGE_EXPR = Pattern.compile(
        "(?i)deal\\s+(?:it|them|each\\s+of\\s+them)\\s+damage\\s+equal\\s+to\\s+" +
        "(?:" +
            "(?<highest>the\\s+highest(?:\\s+power)?\\s+Forward(?:\\s+you\\s+control)?(?:'s\\s+power)?)" +
            "|half\\s+of\\s+(?<halfcard>.+?)'s\\s+power(?:\\s*\\(\\s*round\\s+(?<halfrounding>up|down)[^)]*\\))?" +
            "|(?<halfitspower>half\\s+of\\s+(?:its|their)\\s+power)(?:\\s*\\(\\s*round\\s+(?<halfitsrounding>up|down)[^)]*\\))?" +
            "|(?<itspower>(?:its|their)\\s+power)(?:\\s+minus\\s+(?<minus>\\d+))?" +
            "|(?<dullforward>the\\s+power\\s+of\\s+the\\s+dull(?:ed)?\\s+Forward)" +
            "|(?<discardedfwd>the\\s+discarded\\s+Forward(?:'s\\s+power)?)" +
            "|(?<bzcostfwd>the\\s+power\\s+of\\s+the\\s+Forward\\s+put\\s+in(?:to)?\\s+the\\s+Break\\s+Zone)" +
            "|(?<card>.+?)'s?\\s+power" +
        ")"
    );
    /**
     * Matches "&lt;SourceCardName&gt; and the chosen Forward deal damage equal to their respective power to the other."
     * Used as a followup after "Choose 1 Forward …" to apply simultaneous power-as-damage between
     * the source card and the selected target.
     * <ul>
     *   <li>{@code srcname} — the card name on the left side of "and the chosen Forward"; verified
     *       against the ability's source card at match time.</li>
     *   <li>{@code bkpthresh} — the Backup count the exchange is gated on, or null when it is
     *       unconditional. Dyne 25-064C is the corpus's only gated printing.</li>
     * </ul>
     *
     * <p>The gate sits ahead of {@code srcname} rather than being spliced in by the caller
     * because {@code srcname} is lazy: left to itself it swallows the whole "If you control 5 or
     * more Backups, Dyne" clause, fails the source-name check, and the followup goes unclaimed.
     * The choice is still made when the gate is false — only the damage is withheld.
     */
    static final Pattern FOLLOWUP_MUTUAL_POWER_DAMAGE = Pattern.compile(
        "(?i)(?:If\\s+you\\s+control\\s+(?<bkpthresh>\\d+)\\s+or\\s+more\\s+Backups?,\\s*)?" +
        "(?<srcname>.+?)\\s+and\\s+the\\s+chosen\\s+Forward\\s+deal\\s+damage\\s+equal\\s+to\\s+their\\s+respective\\s+power\\s+to\\s+the\\s+other[.!]?"
    );
    /**
     * Matches "Reveal the top card of opponent's deck. If it is a [Type], &lt;then&gt;. If it is
     * not a [Type], &lt;otherwise&gt;." — Shinryu 14-115L.
     *
     * <p>Read whole, and read <em>early</em>. Both branches are ordinary effects that parse on
     * their own, and the first of them is a mass power loss — so left to the general chain this
     * text was claimed by {@code AllFieldPowerBoost}, which found "all the Forwards opponent
     * controls lose 7000 power" in the middle of it and applied that unconditionally, dropping the
     * reveal, the condition and the draw with it.
     *
     * <p>The two type words are captured separately so the pattern can require they agree: a card
     * asking about a Forward and then about a Backup would be two conditions, not one branch.
     */
    static final Pattern REVEAL_OPPONENT_TOP_BRANCH_ON_TYPE = Pattern.compile(
        "(?is)^\\s*reveal\\s+the\\s+top\\s+card\\s+of\\s+(?:your\\s+)?opponent'?s?\\s+deck[.!]?\\s+" +
        "If\\s+it\\s+is\\s+an?\\s+(?<type>Forward|Backup|Monster|Summon|Character),\\s+" +
        "(?<then>.+?)[.!]\\s+" +
        "If\\s+it\\s+is\\s+not\\s+an?\\s+(?<type2>Forward|Backup|Monster|Summon|Character),\\s+" +
        "(?<otherwise>.+?)[.!]?\\s*$"
    );
    /**
     * Matches "Reveal any number of cards from your hand. Deal it N damage for each different
     * Element among the revealed cards." — Ace 16-002H, the payoff of a choose.
     *
     * <p>The reveal is part of the payoff rather than a cost: nothing leaves the hand, and the only
     * thing it produces is the multiplier. Read as one followup for that reason — splitting it
     * would leave a "deal it N damage for each ..." with no idea what it was counting.
     */
    static final Pattern FOLLOWUP_REVEAL_HAND_DAMAGE_PER_ELEMENT = Pattern.compile(
        "(?i)Reveal\\s+any\\s+number\\s+of\\s+cards\\s+from\\s+your\\s+hand[.!]?\\s+" +
        "Deal\\s+it\\s+(?<amount>\\d+)\\s+damage\\s+for\\s+each\\s+different\\s+Element\\s+" +
        "among\\s+the\\s+revealed\\s+cards[.!]?"
    );
    /**
     * Matches "The Forward that entered the field deals damage equal to its power to the chosen
     * Forward." — Noctis 18-139S, the payoff of a watcher on someone else's arrival.
     *
     * <p>Two cards in one sentence, and neither is a pronoun: the source is the Forward that fired
     * the trigger and the target is the one the same ability chose. That is what separates it from
     * {@link #FOLLOWUP_MUTUAL_POWER_DAMAGE}, whose source is the card printing the ability, and
     * from the pronoun followups, whose source is nothing at all.
     */
    static final Pattern FOLLOWUP_ENTERED_FORWARD_POWER_DAMAGE_TO_CHOSEN = Pattern.compile(
        "(?i)The\\s+Forward\\s+that\\s+entered\\s+the\\s+field\\s+deals\\s+damage\\s+" +
        "equal\\s+to\\s+its\\s+power\\s+to\\s+the\\s+chosen\\s+Forward[.!]?"
    );
    /**
     * 7-084C Yojimbo's followup, end to end: "The former gains +1000 power until the end of the
     * turn. Then, each Forward deals damage equal to its power to the other. If Yojimbo results
     * from an EX Burst, the former gains +3000 power until the end of the turn instead. Then, each
     * Forward deals damage equal to its power to the other." The card spells out the whole effect
     * twice, once per case — there is one boost and one exchange of damage, never two. Must be read
     * ahead of {@link #FOLLOWUP_EACH_FORWARD_MUTUAL_POWER_DAMAGE}, which find()s a mutual-damage
     * sentence and drops the boost. Groups: {@code boost}, {@code exboost}.
     */
    static final Pattern FOLLOWUP_FORMER_BOOST_OR_EXBURST_THEN_MUTUAL_POWER_DAMAGE = Pattern.compile(
        "(?i)^The\\s+former\\s+gains\\s+\\+(?<boost>\\d+)\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\.\\s+" +
        "Then,\\s+each\\s+Forward\\s+deals\\s+damage\\s+equal\\s+to\\s+its\\s+power\\s+to\\s+the\\s+other\\.\\s+" +
        "If\\s+.+?\\s+results\\s+from\\s+an\\s+EX\\s+Burst,\\s+the\\s+former\\s+gains\\s+\\+(?<exboost>\\d+)\\s+" +
        "power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\s+instead\\.\\s+" +
        "Then,\\s+each\\s+Forward\\s+deals\\s+damage\\s+equal\\s+to\\s+its\\s+power\\s+to\\s+the\\s+other[.!]?\\s*$"
    );
    /** Matches "Each Forward deals damage equal to its power to the other." (used in choose-one-each contexts). */
    static final Pattern FOLLOWUP_EACH_FORWARD_MUTUAL_POWER_DAMAGE = Pattern.compile(
        "(?i)Each\\s+Forward\\s+deals\\s+damage\\s+equal\\s+to\\s+its\\s+power\\s+to\\s+the\\s+other[.!]?"
    );
    /**
     * Matches "Deal it/them [base] damage [and [per] more damage] for each/every N [source]".
     * <ul>
     *   <li>{@code base}       — base damage per unit (or fixed base when {@code per} is set)</li>
     *   <li>{@code per}        — additional damage per each unit (the "and N more" form)</li>
     *   <li>{@code group}      — group size from the "for every N" form; absent for "for each",
     *       which is group size 1. The source count is divided by it, rounding down.</li>
     *   <li>{@code selfdmg}    — source is P1's damage-zone count</li>
     *   <li>{@code jobbname}   — bracket job: "[Job (name)] you control"</li>
     *   <li>{@code jobuname}/{@code jobuelement}/{@code jobutype} — the union source
     *       "Job Name or/and-or [Element] Type you control"; a card satisfying both halves
     *       counts once</li>
     *   <li>{@code jobcname}/{@code jobccard} — the union source "Job Name or/and-or Card Name
     *       Name you control"; a card satisfying both halves counts once</li>
     *   <li>{@code jobzname}/{@code jobzcard} — the same union over P1's Break Zone</li>
     *   <li>{@code jobxname}/{@code jobxexcl} — "Job Name other than CardName you control";
     *       every card carrying the name is excluded, not just the ability's source</li>
     *   <li>{@code jobrname}   — "Job Name in your Break Zone and/or Job Name you own removed
     *       from the game", counted across both zones. A backreference ties the two halves to
     *       the same job, since the count they feed takes a single job filter.</li>
     *   <li>{@code jobwname}   — written job: "Job Name you control"</li>
     *   <li>{@code enttype}/{@code entcategory} — "[Category X] Forward(s) that has entered your
     *       field this turn": every arrival this turn, whether or not it is still there</li>
     *   <li>{@code chartype}   — type filter: "Forwards/Characters/etc. you control"</li>
     *   <li>{@code costfilter} — optional exact cost: "of cost N" appended to chartype</li>
     *   <li>{@code bzname}     — card name in P1's Break Zone</li>
     *   <li>{@code bztype}     — card type in P1's Break Zone: "Forwards in your Break Zone";
     *       the value "card" means the whole zone regardless of type</li>
     *   <li>{@code opphand}    — source is the opponent's hand size</li>
     *   <li>{@code ownhand}    — source is the controller's hand size</li>
     *   <li>{@code xpaid}      — source is the X CP value paid for this ability</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_DAMAGE_FOR_EACH = Pattern.compile(
        "(?i)deal\\s+(?:it|them)\\s+(?<base>\\d+)\\s+damage" +
        "(?:\\s+(?<op>and|minus)\\s+(?<per>\\d+)\\s+(?:more\\s+)?damage)?" +
        "\\s+for\\s+(?:each|every\\s+(?<group>\\d+))\\s+" +
        "(?:" +
            "(?<selfdmg>point\\s+of\\s+damage\\s+you\\s+have\\s+received)" +
            "|\\[Job\\s+\\((?<jobbname>[^)]+)\\)\\]\\s+you\\s+control" +
            // The three union branches must all precede the plain Job branch: its reluctant name
            // would otherwise swallow the whole "Warrior of Light or Fire Character" — or
            // "Dragoon and/or Card Name Dragoon" — as one job name and count nothing.
            // Their own order is free; the second half of each is anchored by a distinct literal
            // (an Element word, "Card Name ... you control", "Card Name ... in your Break Zone").
            "|Job\\s+(?<jobuname>.+?)\\s+(?:and/or|or)\\s+(?<jobuelement>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+(?<jobutype>Forwards?|Characters?|Backups?|Monsters?)\\s+you\\s+control" +
            "|Job\\s+(?<jobcname>.+?)\\s+(?:and/or|or)\\s+Card\\s+Name\\s+(?<jobccard>.+?)\\s+you\\s+control" +
            "|Job\\s+(?<jobzname>.+?)\\s+(?:and/or|or)\\s+Card\\s+Name\\s+(?<jobzcard>.+?)\\s+in\\s+your\\s+Break\\s+Zone" +
            // Same reason these two sit ahead of the plain Job branch: it would take
            // "Sky Pirate other than Fran" as one job name. Neither can be confused with a union
            // branch — "other than" holds no free-standing "or", and the cross-zone form names a
            // Job on both sides of its "and/or" where the unions require an Element or "Card Name".
            "|Job\\s+(?<jobxname>.+?)\\s+other\\s+than\\s+(?<jobxexcl>.+?)\\s+you\\s+control" +
            "|Job\\s+(?<jobrname>.+?)\\s+in\\s+your\\s+Break\\s+Zone\\s+and/or\\s+Job\\s+\\k<jobrname>\\s+you\\s+own\\s+removed\\s+from\\s+the\\s+game" +
            "|Job\\s+(?<jobwname>.+?)(?:\\s+(?<jobwtype>Forwards?|Backups?|Monsters?))?\\s+you\\s+control" +
            // "different Element among Characters you control" — 21-094C Shantotto, 27-070C
            // Malboro. Every Element of a Multi-Element card counts (Shantotto's FAQ). Unread, the
            // whole followup fell to the flat-damage branch and dealt 3000 however many there were.
            "|different\\s+Element\\s+among\\s+(?<diffelemtype>Forwards?|Characters?|Backups?|Monsters?)\\s+you\\s+control" +
            // "Category VII Forward that has entered your field this turn" — 25-065R Tifa. A count of
            // arrivals, not of what is on the field now. Unread, the followup fell to the flat
            // damage branch and dealt 3000 however many had entered.
            "|(?:Category\\s+(?<entcategory>\\S+)\\s+)?(?<enttype>Forwards?|Characters?|Backups?|Monsters?)\\s+that\\s+(?:has|have)\\s+entered\\s+your\\s+field\\s+this\\s+turn" +
            "|(?:Category\\s+(?<category>\\S+)\\s+)?(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?(?<chartype>Forwards?|Characters?|Backups?|Monsters?)(?:\\s+of\\s+cost\\s+(?<costfilter>\\d+))?\\s+you\\s+control" +
            "|Card\\s+Name\\s+(?<bzname>\\S+(?:\\s+\\([^)]+\\))?)\\s+in\\s+your\\s+Break\\s+Zone" +
            // Must follow the Card Name branch: a bare type noun would not match "Card Name X",
            // but keeping the specific zone phrasing first mirrors how the field branches are ordered.
            // "card" is the untyped whole-zone count (Atomos, Cyan), not another card type.
            "|(?<bztype>Forwards?|Characters?|Backups?|Monsters?|Summons?|Cards?)\\s+in\\s+your\\s+Break\\s+Zone" +
            "|(?<opphand>card\\s+in\\s+your\\s+opponent'?s?\\s+hand)" +
            // 17-122C Miranda. Unread, the followup fell to the flat-damage branch and dealt 3000.
            "|(?<ownhand>card\\s+in\\s+your\\s+hand)" +
            "|(?<xpaid>CP\\s+paid\\s+as\\s+X)" +
            // What the ability's own cost took: 13-008R Caetuna, 13-026C Tellah, 4-015H Shadow.
            "|(?<costrfgtype>card|Summon|Forward|Backup|Monster|Character)\\s+removed\\s+by\\s+this\\s+ability's\\s+cost" +
            "|CP\\s+required\\s+to\\s+(?:cast|play)\\s+the\\s+(?<costcp>discarded|removed)\\s+(?:card|Summon|Forward|Backup|Monster|Character)" +
            "|(?<crystal>《C》)\\s+you\\s+have" +
            "|(?<cpDiffElem>CP\\s+of\\s+a\\s+different\\s+Element\\s+you\\s+paid\\s+to\\s+cast\\s+\\S+)" +
        ")" +
        // "(up to 3 Forwards)" — 7-132S Firion's cap on the count. Dropped, four Forwards dealt 8000.
        "(?:\\s*\\(up\\s+to\\s+(?<cap>\\d+)\\s+[^)]+\\))?" +
        "[.!]?"
    );

    // =========================================================================================
    // Dull, freeze and activate followups
    // =========================================================================================
    /** Matches "Activate it" or "Activate them". */
    static final Pattern FOLLOWUP_ACTIVATE = Pattern.compile(
        "(?i)Activate\\s+(?:it|them)\\.?"
    );
    /**
     * "Activate it/them and [Name]." — the chosen card(s) and the ability's own card (30-046C
     * Firion). Shaped as {@link #FOLLOWUP_BREAK_AND_NAMED_CARD} is: the name starts with a capital
     * and is not a verb, so "Activate it and it gains +2000 power" stays with the plain arm.
     * Group {@code name}.
     */
    static final Pattern FOLLOWUP_ACTIVATE_AND_NAMED_CARD = Pattern.compile(
        "(?i)^activate\\s+(?:it|them)\\s+and\\s+" +
        "(?<name>(?-i:[A-Z])(?!(?i:it|they|negate|gain|draw|deal|dull|freeze|return|remove|put|play|choose|select|discard)\\b)[^.!]*?)" +
        "[.!]?$"
    );
    /**
     * "Activate it and it gains "If possible, this Forward must block." until the end of the turn."
     * — 15-010R Vargas. Runs to the end, and is read ahead of {@link #FOLLOWUP_ACTIVATE}, which is its
     * prefix.
     */
    static final Pattern FOLLOWUP_ACTIVATE_AND_GAINS_MUST_BLOCK = Pattern.compile(
        "(?i)\\bactivate\\s+it\\s+and\\s+it\\s+gains\\s+[\"']If\\s+possible,?\\s+this\\s+Forward\\s+must\\s+block\\.?[\"']" +
        "\\s+until\\s+the\\s+end\\s+of\\s+(?:the\\s+)?turn[.!]?$"
    );
    /** Matches "Dull it or activate it." / "Dull them or activate them." — toggle dull/active. */
    static final Pattern FOLLOWUP_DULL_OR_ACTIVATE = Pattern.compile(
        "(?i)Dulls?\\s+(?:it|them)\\s+or\\s+activates?\\s+(?:it|them)[.!]?"
    );
    /**
     * Matches "Dull it or freeze it." / "Dull them or freeze them." — dull if active,
     * freeze if already dulled. (Order-of-words variants like "dull or freeze it" are not used in card text.)
     */
    static final Pattern FOLLOWUP_DULL_OR_FREEZE = Pattern.compile(
        "(?i)Dulls?\\s+(?:it|them)\\s+or\\s+freezes?\\s+(?:it|them)[.!]?"
    );
    /** Matches "Dull or Freeze it/them" — compact imperative form used in former/latter effects. */
    static final Pattern FOLLOWUP_DULL_OR_FREEZE_COMPACT = Pattern.compile(
        "(?i)Dull\\s+or\\s+Freeze\\s+(?:it|them)[.!]?"
    );
    /** Matches "dull it/them" or "dulls it/them" (third-person form used in opponent-selects effects). */
    static final Pattern FOLLOWUP_DULL = Pattern.compile(
        "(?i)dulls?\\s+(?:it|them)"
    );
    /**
     * Matches "Dull that Forward." — the demonstrative form, 4-035R Cid Randell.
     *
     * <p>Anchored and read with {@code matches()}, not {@code find()}: the demonstrative is only
     * unambiguous when it is the whole sentence. Inside a longer one it can point at a card named
     * earlier in the same ability rather than at the target already in hand, which is the trap
     * {@link #FOLLOWUP_BREAK_DEMONSTRATIVE} documents for the break wording.
     */
    static final Pattern FOLLOWUP_DULL_DEMONSTRATIVE = Pattern.compile(
        "(?i)^dull\\s+that\\s+(?:Forward|Character|Backup|Monster)\\s*[.!]?$"
    );
    /** Matches "freeze it" or "freeze them". */
    static final Pattern FOLLOWUP_FREEZE = Pattern.compile(
        "(?i)freeze\\s+(?:it|them)"
    );
    /**
     * Matches "dull it/them and freeze it/them" or compact "dull and freeze it/them"
     * (former/latter effects use a shared pronoun at the end).
     */
    static final Pattern FOLLOWUP_DULL_AND_FREEZE = Pattern.compile(
        "(?i)(?:dull\\s+(?:it|them)\\s+and\\s+freeze|dull\\s+and\\s+freeze)\\s+(?:it|them)"
    );

    // =========================================================================================
    // Delayed and compound followups
    // =========================================================================================
    /**
     * A followup action standing alone as an entire ability, where "it" is the card that fired the
     * trigger rather than one the player chooses — 26-032L Charlotte, "When a Character enters your
     * opponent's field, dull it and Freeze it."
     *
     * <p>{@link #FOLLOWUP_DULL_AND_FREEZE} matches this text, but only ever runs as the followup of
     * a Choose primary, so nothing in the dispatch chains reaches it and the ability resolves to
     * nothing. Anchored with {@code ^...$} on purpose: the followup patterns match with
     * {@code find()}, and a standalone hook on them would claim the tail of every Choose ability.
     *
     * <p>Singular "it" only, for every action listed. The plural "Dull them and Freeze them."
     * always refers to a set chosen in an earlier sentence (10-028L, 15-037L), and {@code parse()}'s
     * sentence-split fallback would otherwise reach this parser with that sentence in isolation —
     * leaving the ability reported as handled while it resolves against a target that was never
     * preloaded. Every action admitted here must be one {@link ActionResolver#parseTargetAction}
     * can build, since that is what actually applies it.
     *
     * <p>Deliberately limited to dull-and-freeze. Sweeping the corpus for a bare singular followup
     * used as an entire ability turns up exactly three: 26-032L Charlotte and 4-039R Rogue, both
     * this wording, and 28-043R Gi Nattak's "break it" — which is a delayed effect on a Forward
     * chosen by an earlier trigger, with nothing preloaded when it runs. Every other occurrence of
     * "break it", "freeze it" and the rest is a Choose followup, Breaktouch (handled in
     * {@code DamageResolver}) or a Remedi-style pay-or-else watcher, all already resolved
     * elsewhere. Admitting them here gains no card and costs accuracy: the shorter forms are
     * sub-clauses of larger abilities, and claiming them changed which parser won for 3-030L Kuja
     * and 26-096C Mini Fighter, degrading both descriptions.
     */
    /**
     * "Choose &lt;target&gt;. At the end of your opponent's turn, &lt;action&gt; it." — 28-043R Gi Nattak.
     *
     * <p>The choice happens now and the action lands later, so the two halves cannot be resolved
     * independently: the delayed clause has no target of its own, and the choose clause alone does
     * not parse — a choose with no action is not an effect. The target spec is therefore captured
     * here rather than delegated, and {@code action} goes through
     * {@link ActionResolver#parseTargetAction}.
     *
     * <p>Scoped to "[up to] N [dull | active] Forward(s) opponent controls", which is the whole of
     * this family in the corpus (Gi Nattak, both Azuls, Antlion, Dadaluma, Faris, and Ark Angel TT
     * 8-067R, whose {@code next} turn is never the one under way).
     */
    static final Pattern CHOOSE_THEN_END_OF_OPP_TURN_ACTION = Pattern.compile(
        "(?is)^choose\\s+(?<upto>up\\s+to\\s+)?(?<count>\\d+)\\s+(?:(?<cond>dull|active)\\s+)?Forwards?\\s+" +
        "(?:your\\s+)?opponent\\s+controls[.!]\\s+" +
        "At\\s+the\\s+end\\s+of\\s+your\\s+opponent'?s?\\s+(?<next>next\\s+)?turn,\\s*(?<action>.+?)\\s*[.!]?$"
    );
    /**
     * <p>"Break that Character" is admitted alongside the dull-and-freeze forms despite the
     * caution above, because the demonstrative is not the ambiguous "it" that made the earlier
     * widening unsafe: a corpus sweep finds no other bare "break that Character" sentence, and
     * every "that Forward" that does appear (20-102L, 28-010R, 4-035R, 14-038H) carries a
     * "When/If you do so" prefix binding it to a card named earlier in its own ability. The
     * anchors on both this pattern and {@link #FOLLOWUP_BREAK_DEMONSTRATIVE} keep those out, and
     * the Forward wording stays out entirely because it is Breaktouch's.
     */
    /**
     * "Deal it N damage. If the Forward entered play without paying for its CP cost, deal it M
     * damage instead." — Cid (FFBE) 10-052L, whose whole ability watches the opponent's arrivals.
     *
     * <p>Both sentences are about the card that fired the trigger, so this is read whole rather
     * than as a base plus a rider: "it" and "the Forward" are the same card, and there is no
     * earlier clause for either to point back at.
     */
    static final Pattern TRIGGERED_DAMAGE_INSTEAD_IF_ENTERED_UNPAID = Pattern.compile(
        "(?i)^deal\\s+it\\s+(?<base>\\d+)\\s+damage[.!]?\\s+" +
        "If\\s+the\\s+(?:Forward|Character|Backup|Monster)\\s+entered\\s+play\\s+" +
        "without\\s+paying\\s+for\\s+its\\s+CP\\s+cost,\\s+" +
        "deal\\s+it\\s+(?<alt>\\d+)\\s+damage\\s+instead[.!]?\\s*$"
    );
    static final Pattern TRIGGERED_TARGET_ACTION_BARE = Pattern.compile(
        "(?i)^(?:dull\\s+it\\s+and\\s+freeze\\s+it|dull\\s+and\\s+freeze\\s+it" +
        // "Freeze it." alone — 13-109R Hope, whose trigger already dulled the card, so only the
        // freeze is left to print. Order against its two neighbours does not matter: the whole
        // alternation is anchored and read with matches(), so "dull it and freeze it" cannot be
        // claimed by this shorter arm the way it could under find().
        "|freeze\\s+it" +
        // "return it to its owner's hand" — 2-136R Porom, whose trigger watches herself *and* the
        // Palom beside her, so "it" is whichever of them the opponent chose.
        //
        // The one arm here whose words are also the Choose family's followup wording, which is the
        // caution this pattern's javadoc raises. It is safe only because the whole alternation is
        // anchored and read with matches(): all 92 corpus printings of the sentence carry a
        // "Choose …" in front of it within the same ability, and every one of those is a longer
        // string this cannot match. Porom's is the only bare one.
        "|return\\s+it\\s+to\\s+its\\s+owner'?s\\s+hand" +
        "|break\\s+that\\s+Character" +
        // "deal that Forward N damage" — 26-083H Elena, whose trigger preloads the Forward that
        // dealt her damage. Demonstrative only, like the arm below; anchored, so 1-013H Sazh's
        // "… deal that Forward 4000 damage instead" and 12-002H Amaterasu's conditional are longer
        // strings this cannot match.
        "|deal\\s+that\\s+(?:Forward|Character)\\s+\\d+\\s+damage" +
        // 4-111H Behemoth's granted answer, off the same preloaded dealer.
        "|deal\\s+that\\s+Forward\\s+damage\\s+equal\\s+to\\s+half\\s+of\\s+the\\s+received\\s+damage" +
        "\\s+\\(round\\s+up\\s+to\\s+the\\s+nearest\\s+1000\\)" +
        // "that Forward gains +N power [and Haste/...] until the end of the turn" — 8-097H Jake.
        // The demonstrative form only: "it gains ..." is the Choose family's followup wording and
        // belongs to a card an earlier clause picked, not to the one that fired the trigger.
        // Jake is the only card printing this as a whole effect (14-038H Lugae prints the same
        // words behind an "If you do so," and so is never a bare sentence).
        "|that\\s+(?:Forward|Backup|Monster|Character)\\s+gains\\s+\\+\\d+\\s+power" +
        "(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*" +
        "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)\\s*[.!]?$"
    );

    /**
     * "Until the end of the turn, it gains +N power[, Haste/First Strike/Brave]." read as a grant to
     * the card that fired an "enters your field" trigger — 13-009H Selphie, the one printing.
     *
     * <p>Deliberately <em>not</em> an arm of {@link #TRIGGERED_TARGET_ACTION_BARE}, which admits
     * only the demonstrative "that Forward gains …" for the reason stated there: "it gains" is the
     * Choose family's followup wording, and every other printing of this sentence has a choose in
     * front of it. Three of them (11-066C Antlion, 25-056L Wol, 22-057R Carbuncle) reach
     * {@link ActionResolver#parse} as a choose secondary and would start consuming preloaded
     * targets instead of the card they chose.
     *
     * <p>So this is reachable only from {@link ActionResolver#parsePayGatedFollowup}, the followup
     * slot of "pay 《…》. When you do so, …", where no choose can precede it and "it" has nothing to
     * mean but the card that entered.
     */
    static final Pattern PAY_GATED_ENTERING_CARD_GRANT = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:(?:the|your)\\s+)?turn\\s*,\\s+" +
        "(?:it|they)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+power" +
        "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)\\s*[.!]?$"
    );
    /**
     * "It gains [+N power][ and] [Haste/First Strike/Brave] until the end of the turn." — the
     * duration-last order of {@link #PAY_GATED_ENTERING_CARD_GRANT}, printed as the whole effect of
     * a watcher whose "it" is the card it watched: the Forward that entered for 26-006C Zack (+2000
     * power) and 29-093L Meia (Haste), the Forward that attacked for 1-187S Cloud, 14-120H Tifa and
     * 26-020C Lanista. Claimed only as the whole effect of the printing card's own watcher, for the
     * same reason: see {@link ActionResolverState#tryParseWatcherEnteredForwardGrant} and
     * {@link ActionResolverState#tryParseWatcherAttackerGrant}.
     *
     * <p>Groups {@code amount} (absent for a keyword-only grant) and {@code traits}.
     */
    static final Pattern WATCHER_SUBJECT_GRANT_DURATION_LAST = Pattern.compile(
        "(?i)^(?:it|they)\\s+gains?\\s+(?:\\+(?<amount>\\d+)\\s+power)?" +
        "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*[.!]?$"
    );

    /**
     * The demonstrative subject of a triggered-target sentence — "that Forward", "that Character".
     *
     * <p>Rewritten to "It" before {@link ActionResolver#parseTargetAction} sees the sentence, so
     * the whole Choose-followup vocabulary applies unchanged. The two say the same thing about the
     * same card; only the trigger's sentence has to name the type because there is no earlier
     * clause for a pronoun to point back at.
     */
    static final Pattern TRIGGERED_TARGET_DEMONSTRATIVE_SUBJECT = Pattern.compile(
        "(?i)^that\\s+(?:Forward|Backup|Monster|Character)\\s+"
    );
    /** Matches "Dull it/them and deal it/them N damage". Group {@code amount} is the damage value. */
    static final Pattern FOLLOWUP_DULL_AND_DAMAGE = Pattern.compile(
        "(?i)dull\\s+(?:it|them)\\s+and\\s+deal\\s+(?:it|them)\\s+(?<amount>\\d+)\\s+damage"
    );
    /**
     * "Deal it/them N damage and dull it/them." — the same pair in the other order: 25-069C
     * Varghidpolis, 13-124C Noel, 23-084C G'raha Tia, 29-023C Goblin. Anchored end to end, because
     * {@link #FOLLOWUP_DAMAGE} finds the damage half alone and was dropping the dull.
     */
    static final Pattern FOLLOWUP_DAMAGE_AND_DULL = Pattern.compile(
        "(?i)^deal\\s+(?:it|them)\\s+(?<amount>\\d+)\\s+damage\\s+and\\s+dull\\s+(?:it|them)[.!]?\\s*$"
    );
    /**
     * Matches split-target effects of the form:
     * "[action A] the first [type] [suffix] [sep] [action B] the other"
     * where action B is drawn from a known vocabulary.
     * <ul>
     *   <li>{@code firstpfx}    — verb phrase before "the first [type]"
     *                             (e.g. "Dull", "Remove", "Deal 8000 damage to")</li>
     *   <li>{@code firstsfx}    — optional non-comma text after "the first [type]"
     *                             (e.g. " from the game", " to its owner's hand")</li>
     *   <li>{@code othereffect} — effect for the second chosen target
     *                             (one of: dull and freeze, activate, break, dull, freeze,
     *                              remove from the game, return to its owner's hand)</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_FIRST_AND_OTHER = Pattern.compile(
        "(?i)(?<firstpfx>.+?)\\s+the\\s+first\\s+(?:Forward|Backup|Character|Monster|one)" +
        "(?<firstsfx>[^,]*?)[,.]?\\s+(?:and\\s+)?" +
        "(?<othereffect>dull\\s+and\\s+freeze|activate|break|dull|freeze" +
        "|remove\\s+from\\s+the\\s+game|return\\s+to\\s+its\\s+owner'?s\\s+hand)" +
        "\\s+the\\s+other\\.?$"
    );
    /**
     * Matches the two printings that trade the source card for whatever it is in Battle with:
     * "Break [Self] as well as the Forward that blocks or is blocked by [Self]." (2-114C Ninja)
     * and "break [Self] and any Forwards that are blocked by [Self]." (17-068R Duke Snakeheart).
     *
     * <p>One pattern because one thing happens. Ninja's is an action ability usable from either
     * side of a Battle, so it names both roles; Duke Snakeheart's fires off "When Duke Snakeheart
     * blocks", where he can only ever be the blocker, so it names the one role he can be in. Either
     * way the Forwards meant are those the Battle pairs him with, which is what
     * {@link GameContext#combatBattlePartnersOf} answers.
     *
     * <p>Both names are captured so the parser can check them against the source: the sentence
     * only means the source card, and reading it off a text naming something else would break the
     * wrong pair.
     */
    static final Pattern BREAK_SELF_AND_BATTLE_PARTNER = Pattern.compile(
        "(?i)^Break\\s+(?<name>.+?)\\s+" +
        "(?:as\\s+well\\s+as\\s+the\\s+Forward\\s+that\\s+blocks\\s+or\\s+is\\s+blocked\\s+by" +
        "|and\\s+any\\s+Forwards?\\s+that\\s+(?:is|are)\\s+blocked\\s+by)" +
        "\\s+(?<name2>.+?)[.!]?$"
    );
    /**
     * Matches "Until the end of the turn, all the Forwards opponent controls lose &lt;traits&gt;." —
     * 15-022C Amidatelion, whose whole ability is stripping keywords off the opposing board.
     *
     * <p>Distinct from {@link #ALL_FIELD_POWER_BOOST_PATTERN}, which spells the same "all the
     * Forwards … lose" shape but requires a power figure: this one moves no power at all, so that
     * pattern could never reach it.
     */
    static final Pattern ALL_OPP_FORWARDS_LOSE_TRAITS_EOT = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+all\\s+(?:the\\s+)?Forwards?\\s+" +
        "(?:your\\s+)?opponent\\s+controls\\s+lose\\s+" +
        "(?<traits>(?:Haste|First\\s+Strike|Brave)" +
        "(?:\\s*,\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*" +
        "(?:\\s+and\\s+(?:Haste|First\\s+Strike|Brave))?)[.!]?$"
    );
    /**
     * Matches "Remove [Self] from the game. At the beginning of your next Main Phase 1, play
     * [Self] onto the field." — 23-051L Hope's self-blink across the turn boundary — and 17-056L
     * Noel's "remove Noel from the game. If you do so, at the beginning of …" (group
     * {@code ifDoSo}).
     *
     * <p>Must be read as one sentence pair: on its own the first half is an ordinary
     * remove-from-game, which is exactly what used to happen — Hope left and never came back.
     */
    static final Pattern REMOVE_SELF_RETURN_NEXT_MAIN_PHASE_1 = Pattern.compile(
        "(?i)^Remove\\s+(?<name>.+?)\\s+from\\s+(?:the\\s+)?game\\.\\s+(?<ifDoSo>If\\s+you\\s+do\\s+so,\\s+)?" +
        "At\\s+the\\s+beginning\\s+of\\s+your\\s+next\\s+Main\\s+Phase\\s+1,\\s+" +
        "play\\s+(?<name2>.+?)\\s+onto\\s+the\\s+field[.!]?$"
    );
    /**
     * Matches "When that Forward leaves the field this turn, put [Self] into the Break Zone." —
     * the drawback half of 7-055R Chocobo's power lend, attached to the Forward just chosen.
     * Groups: {@code subject} — "that Forward"; {@code effect} — the delayed ability's effect;
     * {@code name} — the card it puts.
     */
    static final Pattern SECONDARY_WHEN_TARGET_LEAVES_PUT_SELF_TO_BZ = Pattern.compile(
        "(?i)^When\\s+(?<subject>that\\s+(?:Forward|Character))\\s+leaves\\s+the\\s+field\\s+this\\s+turn,\\s+" +
        "(?<effect>put\\s+(?<name>.+?)\\s+into\\s+the\\s+Break\\s+Zone[.!]?)$"
    );
    /**
     * Matches "Choose 1 Summon. If it deals damage to a Forward this turn, the damage increases by N
     * instead." — 13-065R Rydia. The Summon is one on the Stack; the same sentence about a chosen
     * Forward is {@link #FOLLOWUP_OUTGOING_DMG_BOOST_THIS_TURN}.
     */
    static final Pattern CHOOSE_STACK_SUMMON_DAMAGE_INCREASES = Pattern.compile(
        "(?is)^Choose\\s+1\\s+Summon[.!]?\\s+If\\s+it\\s+deals\\s+damage\\s+to\\s+a\\s+Forward\\s+this\\s+turn,\\s+" +
        "the\\s+damage\\s+increases\\s+by\\s+(?<amount>\\d+)\\s+instead[.!]?$"
    );
    /**
     * Matches "Choose 1 Summon or auto-ability. During this turn, if it deals damage to a Forward
     * or a player, the damage becomes 0 instead." — 29-012H Neon's Runic.
     *
     * <p>The sibling of {@link #STANDALONE_CANCEL_STACK_ENTRY_PATTERN}: same choice off the Stack,
     * a softer answer to it. Anchored whole so it cannot claim the cancel wording, which shares
     * its first sentence exactly.
     */
    static final Pattern CHOOSE_STACK_ENTRY_ZERO_ITS_DAMAGE = Pattern.compile(
        "(?is)^Choose\\s+1\\s+Summon\\s+or\\s+auto-ability[.!]?\\s+" +
        "During\\s+this\\s+turn,\\s+if\\s+it\\s+deals\\s+damage\\s+to\\s+a\\s+Forward\\s+or\\s+a\\s+player,\\s+" +
        "the\\s+damage\\s+becomes\\s+0\\s+instead[.!]?$"
    );
    /**
     * Matches "It gains +N power until the end of the turn. If you control &lt;condition&gt;, it gains
     * +M power until the end of the turn instead." — 4-090R Biggs, whose lend is bigger while it
     * has Wedge to work with.
     *
     * <p>"Instead" is load bearing: the two grants replace one another rather than stacking, so
     * the condition picks a single figure. Both halves are captured to keep the parser from
     * assuming the second is the larger.
     */
    static final Pattern FOLLOWUP_POWER_BOOST_CONTROL_GATED_INSTEAD = Pattern.compile(
        "(?is)^It\\s+gains\\s+\\+(?<base>\\d+)\\s+power\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?\\s+" +
        "If\\s+you\\s+control\\s+(?<cond>.+?),\\s+it\\s+gains\\s+\\+(?<alt>\\d+)\\s+power\\s+" +
        "until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s+instead[.!]?$"
    );
    /**
     * Matches "It loses N power until the end of the turn. If there are M or more &lt;filter&gt; in
     * your Break Zone, it loses K power until the end of the turn instead." — 22-075H Edea, the
     * Break-Zone-count sibling of {@link #FOLLOWUP_POWER_BOOST_CONTROL_GATED_INSTEAD}.
     *
     * <p>Read off the whole followup for that pattern's reason, and "instead" is load bearing the
     * same way: one figure or the other, never both. Split, the upgrade lands in the secondary
     * chain where the plain power-reduce arm {@code find()}s "it loses 8000 power" out of the
     * middle of it and applies that on top of the base, with the count nowhere.
     *
     * <p>The filter is handed to {@link ActionResolverGate#breakZoneCounterFor}, so this and
     * {@link #BREAK_ZONE_COUNT_GATE} cannot disagree about what a phrase counts.
     */
    static final Pattern FOLLOWUP_POWER_REDUCE_BZ_COUNT_GATED_INSTEAD = Pattern.compile(
        "(?is)^It\\s+loses\\s+(?<base>\\d+)\\s+power\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?\\s+" +
        "If\\s+(?:there\\s+are|you\\s+have)\\s+(?<count>\\d+)\\s+or\\s+more\\s+(?<filter>.+?)\\s+" +
        "in\\s+your\\s+Break\\s+Zone,\\s+it\\s+loses\\s+(?<alt>\\d+)\\s+power\\s+" +
        "until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s+instead[.!]?$"
    );
    /**
     * Matches "&lt;action on the chosen Character&gt;. If you control &lt;condition&gt;, &lt;field-wide
     * sweep&gt; instead." — the Opus 23 common cycle, where the upgrade does not just change a figure
     * but changes <em>who the effect hits</em>: 23-101C Dancer, 23-081C Puppetmaster, 23-049C Ninja
     * and 23-058C Dark Knight all print "choose 1 Forward. &lt;do X to it&gt;. If you control 5 or
     * more Backups, &lt;do X to a whole row&gt; instead."
     *
     * <p>That is what separates this from {@link #FOLLOWUP_POWER_BOOST_CONTROL_GATED_INSTEAD} and
     * {@link #FOLLOWUP_POWER_REDUCE_BZ_COUNT_GATED_INSTEAD}, whose upgrades keep the chosen target
     * and swap only the number. This one must be checked <em>after</em> both: its {@code base} and
     * {@code alt} groups are deliberately unspecified, so it would otherwise claim their wordings
     * and hand the upgrade's targetless "it gains +N power" to a parser with nothing to apply it to.
     *
     * <p>Neither half is spelled out here. {@code base} goes to the target-action reader and
     * {@code alt} back through {@code parse} as a standalone sentence, so both halves are read by
     * the machinery that already owns them and the branch claims nothing it cannot resolve.
     *
     * <p>{@code alt} must contain "all the" — the marker that the upgrade really is a sweep. It is
     * the guard that keeps this general pattern off the two narrower ones above, whose alternatives
     * name no row; without it, "it gains +2000 power ... instead" reads as an upgrade this branch
     * would resolve against the wrong target set.
     *
     * <p>Groups: {@code base} — the action on the chosen Character; {@code cond} — the control
     * condition, comma-free as {@code CardData.parseControlCondition} takes it; {@code alt} — the
     * sweep that replaces the base when the condition holds.
     */
    static final Pattern FOLLOWUP_CONTROL_GATED_SWEEP_INSTEAD = Pattern.compile(
        "(?is)^(?<base>.+?)[.!]\\s+If\\s+you\\s+control\\s+(?<cond>[^,]+),\\s+" +
        "(?<alt>(?=.*?\\ball\\s+the\\b).+?)\\s+instead[.!]?\\s*$"
    );
    /**
     * Matches "Deal it damage equal to [Self]'s power. If you discarded a Summon to pay this
     * ability's cost, deal it double the damage of the power of [Self] instead." — 29-107C Seer
     * (FFTA2), whose 《Dull》, discard 1 card cost pays double when the discard was a Summon.
     *
     * <p>Both names are captured so the parser can hold them against the source: the sentence is
     * about the card carrying it, and the doubled figure is its power, not the target's.
     */
    static final Pattern FOLLOWUP_DAMAGE_SELF_POWER_DOUBLED_IF_SUMMON_DISCARD = Pattern.compile(
        "(?is)^Deal\\s+it\\s+damage\\s+equal\\s+to\\s+(?<name>.+?)'s\\s+power[.!]?\\s+" +
        "If\\s+you\\s+discarded\\s+a\\s+Summon\\s+to\\s+pay\\s+this\\s+ability's\\s+cost,\\s+" +
        "deal\\s+it\\s+double\\s+the\\s+damage\\s+of\\s+the\\s+power\\s+of\\s+(?<name2>.+?)\\s+instead[.!]?$"
    );

    // =========================================================================================
    // Break, element change and ability loss
    // =========================================================================================
    /** Matches "Break it" or "Break them". */
    static final Pattern FOLLOWUP_BREAK = Pattern.compile(
        "(?i)Break\\s+(?:it|them)"
    );
    /**
     * Matches "Break it and draw N card(s)." — Jecht 14-108H's upgraded arm.
     *
     * <p>Must be read ahead of {@link #FOLLOWUP_BREAK}, which is unanchored: it matches the "Break
     * it" prefix of this sentence and would silently drop the draw. Group {@code draw} — the count.
     */
    /**
     * "Break it/them and [Name]." — the chosen card(s) and a named card of your own, which on every
     * printing is the ability's source (16-084R Leslie, 19-082H Lightning, 28-080C Gurdy). The name
     * must start with a capital and may not be a verb, so "break it and draw 1 card" stays with
     * {@link #FOLLOWUP_BREAK_AND_DRAW}. Group {@code name}.
     */
    static final Pattern FOLLOWUP_BREAK_AND_NAMED_CARD = Pattern.compile(
        "(?i)^break\\s+(?:it|them)\\s+and\\s+" +
        "(?<name>(?-i:[A-Z])(?!(?i:draw|deal|dull|freeze|return|remove|put|play|gain|choose|select|discard)\\b)[^.!]*?)" +
        "[.!]?$"
    );

    static final Pattern FOLLOWUP_BREAK_AND_DRAW = Pattern.compile(
        "(?i)Break\\s+(?:it|them)\\s+and\\s+draw\\s+(?<draw>\\d+)\\s+cards?[.!]?"
    );
    /**
     * Matches "Its/Their Element becomes [Element]." — the chosen-target element change printed on
     * 12-021R Necron, with its permanence reminder optionally trailing.
     *
     * <p>Anchored at the start so it cannot claim the tail of a longer sentence that merely ends
     * this way; the reminder is optional because the same effect is printed with and without it.
     */
    static final Pattern FOLLOWUP_ELEMENT_BECOMES = Pattern.compile(
        "(?i)^(?:Its|Their)\\s+Elements?\\s+becomes?\\s+" +
        "(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)[.!]?\\s*" +
        "(?:\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\)[.!]?)?\\s*$"
    );
    /**
     * Matches a whole effect followed by a conditional replacement of it — "&lt;base&gt;. If
     * &lt;condition&gt;, &lt;upgrade&gt; instead." — where both halves are self-contained effects.
     *
     * <p>16-140S Sin, 17-048C Thief and 17-111C Chemist. Each was claimed by an ordinary
     * {@code find()} parser off the base sentence alone, which discarded the replacement: Sin broke
     * its own controller's Forwards at 6 damage, where the card says it should spare them.
     *
     * <p>Anchored end to end and read with {@code matches()}, and the condition group stops at the
     * first comma, so the pattern cannot reach across a sentence boundary into a neighbouring
     * ability. The base group is reluctant, so it ends at the <em>first</em> "If …, … instead"
     * rather than the last.
     *
     * <p>The upgrade must be a whole effect, which is what
     * {@link ActionResolver#tryParseEffectThenConditionalInstead} enforces by requiring it to parse
     * on its own. That is the guard that keeps this pattern off the much larger family whose
     * replacement clause points back at a chosen target ("deal it 8000 damage instead" — 17-018C
     * Mystic Knight and friends, already read by the Choose chain's own instead arm) and off the
     * modal "select up to 2 of the 3 following actions instead" family, whose replacement is
     * resolved by {@code AutoAbilityTriggers} rather than by a {@code Consumer}.
     */
    static final Pattern EFFECT_THEN_CONDITIONAL_INSTEAD = Pattern.compile(
        "(?i)^(?<base>.+?)[.!]\\s+If\\s+(?<cond>[^,]+),\\s*(?<upgrade>.+?)\\s+instead[.!]?\\s*$",
        Pattern.DOTALL
    );



    /**
     * Matches a whole-sentence "Freeze it." — the one bare target action that means two different
     * cards depending on where it sits.
     *
     * <p>As a trigger's whole effect it is 13-109R Hope's, naming the card the trigger just dulled,
     * and {@link #TRIGGERED_TARGET_ACTION_BARE} admits it for that. As the payoff of a "If you do
     * so," sequence it is 3-030L Kuja's, naming the Forward the same ability chose two clauses
     * earlier. {@link ActionResolver#tryParseWhenYouDoSoSequence} reads this to decline the second
     * reading rather than split Kuja's sentence.
     */
    static final Pattern FOLLOWUP_FREEZE_BARE = Pattern.compile(
        "(?i)^Freeze\\s+it\\s*[.!]?$"
    );
    /**
     * Matches "Break that Character." — the demonstrative form, 5-130R Tonberry.
     *
     * <p>"Character" only, deliberately. "Break that <b>Forward</b>" is Breaktouch's printed
     * wording, and {@code DamageResolver} keys its dedicated break path off
     * {@link ActionResolver#isTriggeredTargetAction}; admitting the Forward form here diverts
     * Breaktouch into the preloaded-target path and breaks it.
     *
     * <p>Anchored, unlike {@link #FOLLOWUP_BREAK}, because it feeds
     * {@link #TRIGGERED_TARGET_ACTION_BARE}: the corpus also carries "When you do so, break that
     * Forward" (20-102L) and similar, whose antecedent is a card named earlier in the same
     * ability rather than the one that fired the trigger.
     */
    static final Pattern FOLLOWUP_BREAK_DEMONSTRATIVE = Pattern.compile(
        "(?i)^Break\\s+that\\s+Character\\s*[.!]?$"
    );
    /**
     * "Break that Forward." — the wording kept out of {@link #FOLLOWUP_BREAK_DEMONSTRATIVE} because
     * Breaktouch prints it. Read only by {@link ActionResolverState#tryParseWatcherBreakEnteringForward},
     * which takes it solely as the whole effect of the source's own enters-field watcher (30-108R
     * Lightning).
     */
    static final Pattern WATCHER_BREAK_ENTERING_FORWARD = Pattern.compile(
        "(?i)^Break\\s+that\\s+Forward\\s*[.!]?$"
    );
    /**
     * Matches "Break the chosen Forward." — the payoff half of 4-087R Delita, whose sentence
     * points back at the Forward the same ability chose two clauses earlier rather than at
     * anything the followup selects for itself.
     *
     * <p>Separate from {@link #FOLLOWUP_BREAK_DEMONSTRATIVE} rather than folded into it: that
     * pattern is deliberately "that Character" only, because admitting the Forward wording there
     * diverts Breaktouch into the preloaded-target path. "the chosen" carries no such clash —
     * nothing in the corpus writes Breaktouch that way.
     *
     * <p>Anchored for the same reason its neighbour is: it is read with {@code matches()}, so it
     * can only claim a sentence that is nothing but the break.
     */
    static final Pattern FOLLOWUP_BREAK_CHOSEN = Pattern.compile(
        "(?i)^Break\\s+the\\s+chosen\\s+(?:Character|Forward|Backup|Monster)s?\\s*[.!]?$"
    );
    /**
     * Matches "As long as [CardName] is on the field, it loses all its abilities." — the standing
     * silence 25-035L Aerith and 20-116R Meliadoul lay on a Character as they enter.
     *
     * <p>Not a duration in turns: the effect lasts exactly as long as the card that made it stays
     * on the field, so it is answered as a live query rather than scheduled for cleanup. Checked
     * ahead of {@link #FOLLOWUP_LOSE_ALL_ABILITIES_EOT}, which reads the same "loses all its
     * abilities" phrase and would be wrong about when it ends — that pattern demands an explicit
     * "until the end of the turn", so today the two cannot both match, but the specific one goes
     * first regardless.
     */
    static final Pattern FOLLOWUP_LOSES_ABILITIES_WHILE_NAMED_ON_FIELD = Pattern.compile(
        "(?i)^As\\s+long\\s+as\\s+(?<name>.+?)\\s+is\\s+on\\s+the\\s+field,\\s+" +
        "(?:it|they)\\s+loses?\\s+all\\s+(?:its|their)\\s+abilities[.!]?$"
    );
    /**
     * Matches "As long as [CardName] is on the field, it does not activate during its controller's
     * Active Phase." -- the standing lock Vincent 16-024H lays on a Backup as he enters, and Unei
     * 5-027R on a Forward.
     *
     * <p>The third of the warden-held followups, beside
     * {@link #FOLLOWUP_LOSES_ABILITIES_WHILE_NAMED_ON_FIELD} and the gains twin, and bounded the
     * same way: not a duration in turns but a live query against the warden still standing.
     *
     * <p>Must be checked ahead of the plain activate branch. {@link #ACTIVATE_NAMED_CARD} scans
     * with find() and reads the word "activate" out of the middle of this sentence, taking
     * "during its controller's Active Phase" for a card name -- which is how Unei's tail was
     * being reported as ActivateNamedCard, an effect that would have activated the very card the
     * sentence locks down if any card were ever so named.
     *
     * <p>"its controller's" is the chosen card's controller, not the warden's: a lock laid on an
     * opponent's Backup bites on the opponent's turn.
     */
    static final Pattern FOLLOWUP_DOES_NOT_ACTIVATE_WHILE_NAMED_ON_FIELD = Pattern.compile(
        "(?i)^As\\s+long\\s+as\\s+(?<name>.+?)\\s+is\\s+on\\s+the\\s+field,\\s+" +
        "(?:it|they)\\s+(?:does|do)\\s+not\\s+activate\\s+during\\s+" +
        "(?:its|their)\\s+controller'?s?\\s+Active\\s+Phase[.!]?$"
    );
    /**
     * Matches "As long as it is on the field, [CardName] does not activate during your Active
     * Phase." -- Reeve 16-104R, the corpus's one printing of the warden relation inverted.
     *
     * <p>Vincent 16-024H and Unei 5-027R lock a card a choice picked and stand as its warden
     * themselves; Reeve locks <em>himself</em>, and the warden is the Forward he just played out of
     * his Break Zone. Same pairing, same live query, the two arguments the other way round -- which
     * is why {@link #FOLLOWUP_DOES_NOT_ACTIVATE_WHILE_NAMED_ON_FIELD} cannot serve: it reads the
     * name in the "As long as" clause as the warden, and here that clause says only "it".
     *
     * <p>What "it" refers to is the card the primary played, so the sentence means nothing apart
     * from that primary. It is not run as an ordinary secondary for that reason -- the secondary
     * slot is handed {@code lastChosenTargets()}, which by then names Break Zone rows the play has
     * already emptied. The PlayOntoField branch arms it instead, off the card it moved.
     *
     * <p>Anchored end to end, and {@code name} is checked against the printing card: the sentence
     * names the card it locks, and a card's own name in its own text means that card.
     */
    static final Pattern SECONDARY_SELF_NOT_ACTIVATE_WHILE_PLAYED_ON_FIELD = Pattern.compile(
        "(?i)^As\\s+long\\s+as\\s+it\\s+is\\s+on\\s+the\\s+field,\\s+(?<name>.+?)\\s+does\\s+not\\s+" +
        "activate\\s+during\\s+your\\s+Active\\s+Phase[.!]?$"
    );
    /**
     * Matches "As long as [CardName] is on the field, it gains +N power[ and [keywords]][ and
     * "This Forward cannot be chosen by your opponent's [scope]."]." -- the standing buff 16-066R
     * Heretical Knight Garland and 15-125R Lunafreya lay on a Forward as they enter, and the
     * positive twin of {@link #FOLLOWUP_LOSES_ABILITIES_WHILE_NAMED_ON_FIELD}.
     *
     * <p>Like that one, not a duration in turns: it lasts exactly as long as the card that made it
     * stays on the field. It must be checked ahead of {@link #FOLLOWUP_POWER_BOOST} and the keyword
     * grants, which scan with {@code find()} for the very "+N power" and "Brave" this sentence
     * contains and would apply both as ordinary until-end-of-turn grants.
     *
     * <p>The quoted clause is restricted to the cannot-be-chosen wording on purpose. It is the only
     * one printed in this shape, and admitting any quotation would mean granting clauses this
     * engine does not read -- the rule the choose chain's other quoted-grant branches follow.
     * <ul>
     *   <li>Group {@code name}   -- the card whose stay on the field sustains the grant</li>
     *   <li>Group {@code amount} -- the power granted</li>
     *   <li>Group {@code traits} -- the keyword list, possibly empty</li>
     *   <li>Group {@code scope}  -- "Summons", "abilities" or "Summons or abilities"; absent when
     *       no clause is quoted</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_GAINS_WHILE_NAMED_ON_FIELD = Pattern.compile(
        "(?i)^As\\s+long\\s+as\\s+(?<name>.+?)\\s+is\\s+on\\s+the\\s+field,\\s+" +
        "(?:it|they)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+power" +
        "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "(?:\\s+and\\s+['\"]This\\s+(?:Forward|Character)\\s+cannot\\s+be\\s+chosen\\s+by\\s+" +
        "your\\s+opponent's\\s+(?<scope>Summons?\\s+or\\s+abilities|Summons?|abilities)[.!]?['\"])?" +
        "[.!]?$"
    );
    /**
     * Matches "As long as it is on the field, [CardName] gains +N power[ and [keywords]]." — the
     * mirror of {@link #FOLLOWUP_GAINS_WHILE_NAMED_ON_FIELD}, and the only printing of it is
     * 20-050C Chocobo. There the chosen Forward sustains the grant and the card that chose it
     * takes the power; on its sibling it is the other way round.
     *
     * <p>Two sentences that read almost alike and mean opposite things, so both are anchored end
     * to end and neither can be reached by the other's text: this one opens on "As long as it",
     * that one on "As long as &lt;name&gt;". Checked next to it and ahead of
     * {@link #FOLLOWUP_POWER_BOOST} for the same reason it is — that pattern scans with
     * {@code find()} for the very "+4000 power" this sentence contains, and would read the grant
     * as an ordinary until-end-of-turn buff on the chosen Forward: wrong card, wrong duration.
     *
     * <p>No quoted-clause arm, unlike the sibling. Nothing is printed in this shape with one, and
     * a grant this engine cannot read is better declined than half-applied.
     * <ul>
     *   <li>Group {@code name}   — the card the power lands on, required to be the source itself</li>
     *   <li>Group {@code amount} — the power granted</li>
     *   <li>Group {@code traits} — the keyword list, possibly empty</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_SOURCE_GAINS_WHILE_CHOSEN_ON_FIELD = Pattern.compile(
        "(?i)^As\\s+long\\s+as\\s+(?:it|they)\\s+(?:is|are)\\s+on\\s+the\\s+field,\\s+" +
        "(?<name>.+?)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+power" +
        "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "[.!]?$"
    );
    /**
     * Matches Ramza 13-121R's followup: "Your opponent puts one of the chosen Forwards into the
     * Break Zone and returns the other to its owner's hand." — the ability's controller names the
     * pair and the opponent decides which of the two fates each one takes.
     *
     * <p>Anchored end to end and read ahead of the Break Zone and return-to-hand followups, which
     * scan with {@code find()} for the very words this sentence is built out of. Either of them
     * would have claimed a fragment and applied one fate to <em>both</em> chosen Forwards, with
     * the opponent's decision — the whole point of the card — dropped in silence.
     */
    static final Pattern FOLLOWUP_OPPONENT_SPLITS_CHOSEN_BREAK_AND_BOUNCE = Pattern.compile(
        "(?i)^Your\\s+opponent\\s+puts\\s+one\\s+of\\s+the\\s+chosen\\s+Forwards\\s+into\\s+the\\s+" +
        "Break\\s+Zone\\s+and\\s+returns\\s+the\\s+other\\s+to\\s+(?:its|his|her|their)\\s+" +
        "owner's\\s+hand[.!]?$"
    );
    /**
     * Matches Arciela 18-128H: "[you may] reveal any number of cards from your hand. When you
     * reveal N or more [Element] cards, [effect]. …" plus the reminder text in parentheses.
     *
     * <p>One reveal feeds every threshold, which the reminder states outright — "(If you reveal 3
     * or more cards of each Element, both effects will be triggered.)" — so the clauses are
     * captured together and measured against a single answer rather than parsed as independent
     * abilities that would each ask again.
     *
     * <p>Anchored end to end, and that is the point of it. Left to the chain, the choose parser
     * found "choose 1 Forward. Deal it 7000 damage." in the middle of the sentence with
     * {@code find()} and ran it <em>unconditionally</em> — no reveal, no Fire count, and the draw
     * dropped. Strictly stronger than the printed card, and the exact failure the fail-closed rule
     * exists for.
     * <ul>
     *   <li>Group {@code clauses} — the run of threshold clauses, split by
     *       {@link #REVEAL_ELEMENT_THRESHOLD_CLAUSE}</li>
     * </ul>
     */
    static final Pattern REVEAL_ANY_NUMBER_ELEMENT_THRESHOLDS = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?reveal\\s+any\\s+number\\s+of\\s+cards\\s+from\\s+your\\s+hand[.!]?\\s+" +
        "(?<clauses>When\\s+you\\s+reveal\\s+\\d+\\s+or\\s+more\\s+.+?)" +
        "\\s*(?:\\([^)]*\\))?\\s*$",
        Pattern.DOTALL
    );
    /**
     * One clause of a {@link #REVEAL_ANY_NUMBER_ELEMENT_THRESHOLDS} run: "When you reveal N or
     * more [Element] cards, [effect]." Found repeatedly, each match ending where the next clause
     * begins, so an effect made of several sentences stays whole.
     * <ul>
     *   <li>Group {@code count}   — the threshold</li>
     *   <li>Group {@code element} — the Element counted</li>
     *   <li>Group {@code effect}  — what happens, parsed on its own terms</li>
     * </ul>
     */
    static final Pattern REVEAL_ELEMENT_THRESHOLD_CLAUSE = Pattern.compile(
        "(?i)When\\s+you\\s+reveal\\s+(?<count>\\d+)\\s+or\\s+more\\s+" +
        "(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+cards?,\\s*" +
        "(?<effect>.+?)" +
        "(?=\\s*When\\s+you\\s+reveal\\s+\\d+\\s+or\\s+more\\s+" +
        "(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+cards?,|\\s*$)",
        Pattern.DOTALL
    );
    /**
     * Matches Thief 8-052C: "Name 1 Element. Your opponent randomly reveals N cards from his/her
     * hand. Select 1 card of the same Element as named among them. Your opponent discards this
     * card."
     *
     * <p>Four sentences describing one exchange, anchored end to end because no part of it stands
     * alone: the naming is worthless without the reveal it filters, and the discard has nothing
     * to take without the selection. The Element is named <em>before</em> the reveal, which the
     * printed order states and which is the whole risk of the card — a guess made blind.
     * <ul>
     *   <li>Group {@code count} — how many cards the opponent reveals</li>
     * </ul>
     */
    static final Pattern NAME_ELEMENT_OPP_RANDOM_REVEAL_SELECT_DISCARD = Pattern.compile(
        "(?i)^Name\\s+1\\s+Element[.!]?\\s+" +
        "Your\\s+opponent\\s+randomly\\s+reveals\\s+(?<count>\\d+)\\s+cards?\\s+from\\s+" +
        "(?:his/her|his\\s+or\\s+her|their)\\s+hand[.!]?\\s+" +
        "Select\\s+1\\s+card\\s+of\\s+the\\s+same\\s+Element\\s+as\\s+named\\s+among\\s+them[.!]?\\s+" +
        "Your\\s+opponent\\s+discards\\s+this\\s+card[.!]?$"
    );
    /**
     * Matches Graff 13-057H: "All the [Element] Forwards and Category [C] Forwards you control
     * gain +N power until the end of the turn." — two filters named as alternatives, in the
     * spelling {@link #UNTIL_EOT_ALL_JOB_CARDNAME_GAIN_POWER_TRAITS_ABILITY} uses for a Job and a
     * card name.
     *
     * <p>Kept apart from {@link #ALL_FIELD_POWER_BOOST_PATTERN}, which carries an
     * {@code element} and a {@code category} group of its own and hands them to the engine as a
     * conjunction. That is the correct reading of its own printings — "all the Earth Category
     * MOBIUS Forwards" is one narrowed set — and the wrong one here, where the two halves are
     * separate sets joined by "and". Widening that pattern instead would have made the same two
     * groups mean different things depending on a word between them.
     *
     * <p>Anchored end to end, so it cannot take a prefix of a longer sentence: Tenzen 24-115R
     * prints the Job/card-name twin of this with a richer payoff, and that one belongs to its
     * own parser.
     * <ul>
     *   <li>Groups {@code element}, {@code category} — the two alternatives</li>
     *   <li>Group {@code targets} — the card types swept</li>
     *   <li>Group {@code control} — which side; {@code verb} and {@code amount} — the change</li>
     * </ul>
     */
    static final Pattern ALL_ELEMENT_AND_CATEGORY_POWER_BOOST = Pattern.compile(
        "(?i)^(?:All\\s+(?:the\\s+)?|The\\s+)" +
        "(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+" +
        "(?<targets>Forwards?|Characters?)\\s+and\\s+" +
        "Category\\s+(?<category>\\S+)\\s+(?:Forwards?|Characters?)" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+(?<verb>gains?|loses?)\\s+\\+?(?<amount>\\d+)\\s+power" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$"
    );
    /**
     * The Demon 20-007L's second and third options: "Name 1 [Job|Element]. Deal N damage to all
     * Forwards [of|with] the named [Element|Job]."
     *
     * <p>Read as one effect over both sentences, because the naming is worthless apart from the
     * sweep it filters and the sweep is <em>wrong</em> apart from the naming.
     * {@link #DEAL_DAMAGE_TO_FORWARDS} carries only exclusive filters ("other than Job Y") and
     * matches with {@code find()}, so it took the prefix "Deal 8000 damage to all Forwards" and
     * ran an unfiltered sweep of both boards with the qualifier dropped. The Job option looked
     * fine in the report — it was named {@code NameJob + DealDamageToForwards} — while doing
     * exactly that.
     *
     * <p>{@code kind} and {@code kind2} are captured separately and the parser requires them to
     * agree. A sentence naming a Job and then filtering on an Element is not something to guess
     * at; declining leaves it visibly unread.
     * <ul>
     *   <li>Groups {@code kind} / {@code kind2} — "Job" or "Element", which must match</li>
     *   <li>Group {@code amount} — the damage dealt to each matching Forward</li>
     * </ul>
     */
    static final Pattern NAME_JOB_OR_ELEMENT_THEN_DAMAGE_MATCHING_FORWARDS = Pattern.compile(
        "(?i)^Name\\s+1\\s+(?<kind>Job|Element)[.!]\\s+" +
        "Deal\\s+(?<amount>\\d+)\\s+damage\\s+to\\s+all(?:\\s+the)?\\s+Forwards?\\s+" +
        "(?:of|with)\\s+the\\s+named\\s+(?<kind2>Job|Element)[.!]?$"
    );
    /**
     * The Demon 20-007L's first option, read off the whole choose followup: "Remove all the cards
     * in your opponent's Break Zone from the game. Deal it N damage for each card removed by this
     * effect."
     *
     * <p>Both sentences together, because the second one's multiplier is the first one's result.
     * Split at the ". ", the removal is a standalone effect the chain already knows and the
     * damage has no count to scale by — which is how this resolved before: the removal half was
     * declined as an unimplemented followup and the damage half as an unimplemented secondary, so
     * the option chose a Forward and did nothing at all.
     * <ul>
     *   <li>Group {@code amount} — damage per card removed</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_RFG_OPP_BZ_DAMAGE_PER_CARD_REMOVED = Pattern.compile(
        "(?i)^Remove\\s+all\\s+the\\s+cards\\s+in\\s+your\\s+opponent'?s\\s+Break\\s+Zone\\s+" +
        "from\\s+the\\s+game[.!]\\s+" +
        "Deal\\s+it\\s+(?<amount>\\d+)\\s+damage\\s+for\\s+each\\s+card\\s+removed\\s+by\\s+" +
        "this\\s+effect[.!]?$"
    );
    /** Matches "It loses all [its] abilities until the end of the turn." */
    static final Pattern FOLLOWUP_LOSE_ALL_ABILITIES_EOT = Pattern.compile(
        "(?i)It\\s+loses\\s+all\\s+(?:its\\s+)?abilities\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /** "Until the end of the turn, it loses all its Categories and all its abilities." — 15-108C Dancer. */
    static final Pattern FOLLOWUP_LOSE_CATEGORIES_AND_ABILITIES_EOT = Pattern.compile(
        "(?i)^Until\\s+the\\s+end\\s+of\\s+(?:the\\s+)?turn,\\s+it\\s+loses\\s+all\\s+its\\s+Categories\\s+" +
        "and\\s+all\\s+its\\s+abilities[.!]?$"
    );
    /**
     * Matches both word orders of "it loses all its abilities and its power becomes N until the
     * end of the turn" — Wakka 1-216S's Status Reels, which wipes abilities and replaces base
     * power in one clause.
     *
     * <p>Must be tried before {@link #FOLLOWUP_LOSE_ALL_ABILITIES_EOT} and
     * {@link #FOLLOWUP_POWER_REDUCE_UNTIL}: with the duration clause leading, the former's
     * "abilities until end of turn" adjacency fails while the latter matches "Until …, it loses"
     * with empty amount and trait groups, so the ability wipe and the power change are both lost.
     *
     * <p>Group {@code power} — the new base power.
     */
    static final Pattern FOLLOWUP_LOSE_ABILITIES_AND_POWER_BECOMES = Pattern.compile(
        "(?i)(?:Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+)?" +
        "(?:it|they)\\s+loses?\\s+all\\s+(?:(?:its|their)\\s+)?abilities\\s+and\\s+" +
        "(?:its|their)\\s+power\\s+becomes?\\s+(?<power>\\d+)" +
        "(?:\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn)?[.!]?"
    );
    /**
     * Matches "[Until the end of the turn, ]it loses all its abilities and N power[ until the end
     * of the turn]." — 27-098L The Emperor and 29-099H Jed: a power loss where Wakka's sibling
     * above has a new base power.
     *
     * <p>Read with {@code matches()}, and ahead of {@link #FOLLOWUP_POWER_REDUCE_UNTIL} for the
     * reason given on that sibling: the latter matches "Until …, it loses" with empty groups and
     * runs a 0-power reduction.
     *
     * <p>Group {@code amount} — the power lost.
     */
    static final Pattern FOLLOWUP_LOSE_ABILITIES_AND_POWER_REDUCE = Pattern.compile(
        "(?i)^(?:Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+)?" +
        "(?:it|they)\\s+loses?\\s+all\\s+(?:(?:its|their)\\s+)?abilities\\s+and\\s+" +
        "(?<amount>\\d+)\\s+power" +
        "(?:\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn)?[.!]?\\s*$"
    );
    /** Matches "Remove it/them from the game". */
    static final Pattern FOLLOWUP_REMOVE_FROM_GAME = Pattern.compile(
        "(?i)Remove\\s+(?:it|them)\\s+from\\s+(?:the\\s+)?game"
    );

    /**
     * "Remove it/them from the game and &lt;effect&gt;." — a second, independent effect joined to the
     * removal (24-070L Lightning: "… and return Lightning to its owner's hand"). Group {@code rest}
     * is parsed on its own. Read ahead of {@link #FOLLOWUP_REMOVE_FROM_GAME}, which find()s the
     * prefix and would drop the rest.
     */
    static final Pattern FOLLOWUP_REMOVE_FROM_GAME_AND_EFFECT = Pattern.compile(
        "(?i)^Remove\\s+(?:it|them)\\s+from\\s+(?:the\\s+)?game\\s+and\\s+(?<rest>.+?)[.!]?\\s*$"
    );

    /** A bare "it"/"them" — a tail that would point back at the card just chosen. */
    static final Pattern PRONOUN_IT_THEM = Pattern.compile("(?i)\\b(?:it|them)\\b");

    /**
     * "Remove them, and all the Forwards and Monsters opponent controls from the game." —
     * 21-074L Neo Exdeath, the only printing that removes what it chose <em>and</em> a whole side
     * of the board in one sentence.
     *
     * <p>Group {@code sweep} is the second pool, read for its card types. Must be checked before
     * {@link #FOLLOWUP_REMOVE_FROM_GAME}, which is read with find() and matches the "Remove them
     * … from the game" that brackets the whole clause — taking the chosen Backups and dropping
     * the sweep, which is the half that decides the game.
     *
     * <p>The comma after "them" is why {@link #FOLLOWUP_REMOVE_FROM_GAME_AND_NAMED} does not
     * already cover this: that one joins a named card with a bare "and".
     */
    static final Pattern FOLLOWUP_REMOVE_FROM_GAME_AND_SWEEP = Pattern.compile(
        "(?i)^Remove\\s+(?:it|them),?\\s+and\\s+all\\s+(?:the\\s+)?" +
        "(?<sweep>(?:Forwards?|Backups?|Monsters?|Characters?)" +
        "(?:\\s+and\\s+(?:Forwards?|Backups?|Monsters?|Characters?))*)\\s+" +
        "opponent\\s+controls\\s+from\\s+(?:the\\s+)?game[.!]?\\s*$"
    );

    // =========================================================================================
    // Remove from game; opponent hand disruption
    // =========================================================================================
    /**
     * Matches the secondary "Then, play the removed Forward onto the field [dull]."
     * Used after a RemoveFromGame primary to play the just-removed card back onto the field.
     * Group {@code dull} — present if the card enters dull.
     */
    static final Pattern SECONDARY_PLAY_REMOVED_ONTO_FIELD = Pattern.compile(
        "(?i)^(?:Then,?\\s+)?play\\s+the\\s+removed\\s+(?:Forward|Character)" +
        "\\s+onto\\s+(?:the\\s+)?field(?:\\s+(?<dull>dull))?[.!]?\\s*$"
    );
    /**
     * Matches "Remove it/them and [CardName] from the game" — chosen target(s) plus a named card.
     * Group {@code named} — the additional card name to remove.
     */
    static final Pattern FOLLOWUP_REMOVE_FROM_GAME_AND_NAMED = Pattern.compile(
        "(?i)Remove\\s+(?:it|them)\\s+and\\s+(?<named>.+?)\\s+from\\s+(?:the\\s+)?game[.!]?"
    );
    /**
     * Matches "Your opponent randomly removes N card(s) in his/her/their hand from the game."
     * Group 1 — count.
     */
    static final Pattern OPPONENT_RANDOM_HAND_RFP = Pattern.compile(
        "(?i)Your\\s+opponent\\s+randomly\\s+removes?\\s+(\\d+)\\s+cards?\\s+in\\s+" +
        "(?:his/her|his|her|their)\\s+hand\\s+from\\s+(?:the\\s+)?game[.!]?"
    );
    /**
     * Matches "Your opponent randomly places N card(s) from their hand at the bottom of their deck."
     * Group 1 — count.
     */
    static final Pattern OPPONENT_RANDOM_HAND_TO_BOTTOM_DECK = Pattern.compile(
        "(?i)Your\\s+opponent\\s+randomly\\s+places?\\s+(\\d+)\\s+cards?\\s+from\\s+" +
        "(?:his/her|his|her|their)\\s+hand\\s+at\\s+the\\s+bottom\\s+of\\s+(?:his/her|his|her|their)\\s+deck[.!]?"
    );
    /**
     * Matches the style "reveal and select from hand to remove from game":
     * "Your opponent reveals their hand. Select N card(s) in their hand.
     *  Your opponent removes it/them from the game."
     * Group 1 — count of cards to select.
     */
    static final Pattern REVEAL_SELECT_HAND_RFP = Pattern.compile(
        "(?i)Your\\s+opponent\\s+reveals?\\s+(?:his/her|his|her|their)\\s+hand[.!]\\s+" +
        "Select\\s+(\\d+)\\s+cards?\\s+in\\s+(?:his/her|his|her|their)\\s+hand[.!]\\s+" +
        "Your\\s+opponent\\s+removes?\\s+(?:it|them)\\s+from\\s+(?:the\\s+)?game[.!]?"
    );
    /**
     * Matches "Your opponent reveals their hand. Select up to N card(s) in their hand.
     * Your opponent removes them from the game. At the end of your opponent's turn, add them
     * to their owner's hand." — 29-054R Great Malboro.
     *
     * <p>The removal is temporary, which is what separates this from
     * {@link #REVEAL_SELECT_HAND_RFP}: the two share a three-sentence prefix, so this must be
     * tried first or the delayed return is silently dropped. Group {@code count} — how many.
     */
    /**
     * {@link #REVEAL_SELECT_HAND_RFP} followed by "You can cast it as though you owned it this
     * turn." — 14-127H Zidane. Anchored. Group {@code count}.
     */
    static final Pattern REVEAL_SELECT_HAND_RFP_CASTABLE_THIS_TURN = Pattern.compile(
        "(?i)^Your\\s+opponent\\s+reveals?\\s+(?:his/her|his|her|their)\\s+hand[.!]\\s+" +
        "Select\\s+(?<count>\\d+)\\s+cards?\\s+in\\s+(?:his/her|his|her|their)\\s+hand[.!]\\s+" +
        "Your\\s+opponent\\s+removes?\\s+(?:it|them)\\s+from\\s+(?:the\\s+)?game[.!]\\s+" +
        "You\\s+can\\s+cast\\s+(?:it|them)\\s+as\\s+though\\s+you\\s+owned\\s+(?:it|them)\\s+this\\s+turn[.!]?" +
        // The use restriction the action ability prints after it; enforced by UseConditions.
        "(?:\\s+You\\s+can\\s+only\\s+use\\s+this\\s+ability\\b[^.]*[.!]?)?\\s*$"
    );
    static final Pattern REVEAL_SELECT_HAND_RFP_UNTIL_END_OF_OPP_TURN = Pattern.compile(
        "(?i)Your\\s+opponent\\s+reveals?\\s+(?:his/her|his|her|their)\\s+hand[.!]\\s+" +
        "Select\\s+(?:up\\s+to\\s+)?(?<count>\\d+)\\s+cards?\\s+(?:from|in)\\s+" +
        "(?:his/her|his|her|their)\\s+hand[.!]\\s+" +
        "Your\\s+opponent\\s+removes?\\s+(?:it|them)\\s+from\\s+(?:the\\s+)?game[.!]\\s+" +
        "At\\s+the\\s+end\\s+of\\s+your\\s+opponent's\\s+turn,?\\s+add\\s+(?:it|them)\\s+to\\s+" +
        "(?:its|their)\\s+owner's\\s+hand[.!]?"
    );
    /**
     * Matches "Your opponent reveals their hand. Select 1 [restriction] card from/in their hand.
     * Your opponent discards this card." — the discard sibling of {@link #REVEAL_SELECT_HAND_RFP}.
     *
     * <p>Group {@code count} — how many. The restriction on what may be selected appears in one
     * of three shapes across the corpus, at most one at a time:
     * {@code cardtype} ("Select 1 <b>Forward</b> from their hand", "1 <b>Character</b> card"),
     * {@code cost} ("Select 1 card <b>of cost 4 or more</b> in their hand") and
     * {@code excl} ("Select 1 card in their hand <b>other than a Backup</b>"). All three are
     * absent for the plain "Select 1 card from their hand".
     */
    static final Pattern REVEAL_SELECT_HAND_DISCARD = Pattern.compile(
        "(?i)Your\\s+opponent\\s+reveals?\\s+(?:his/her|his|her|their)\\s+hand[.!]\\s+" +
        "Select\\s+(?<count>\\d+)\\s+" +
        "(?:(?<cardtype>Forwards?|Backups?|Monsters?|Summons?|Characters?)(?:\\s+cards?)?" +
        "|cards?(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+more)?)" +
        "\\s+(?:from|in)\\s+(?:his/her|his|her|their)\\s+hand" +
        "(?:\\s+other\\s+than\\s+an?\\s+(?<excl>Forward|Backup|Monster|Summon))?[.!]\\s+" +
        "Your\\s+opponent\\s+discards?\\s+(?:this|that|the\\s+selected)\\s+cards?[.!]?"
    );
    /**
     * The one-sentence phrasing of {@link #REVEAL_SELECT_HAND_DISCARD} — "your opponent reveals
     * their hand, and you select 1 card for your opponent to discard from their hand" (16-022R
     * Erwin, 23-020C Red Mage). Same effect, same primitive; only the punctuation differs, so it
     * gets a sibling pattern rather than a widening of that one's rigid three-sentence shape.
     *
     * <p>Anchored end to end. Under {@code find()} the opening clause alone is what
     * {@code OPPONENT_REVEAL_HAND_PATTERN} claims, and that reading resolves the reveal and drops
     * the discard — which is how both cards came to have a replacement clause that would have been
     * weaker than the base clause it replaced.
     */
    static final Pattern REVEAL_HAND_AND_SELECT_DISCARD = Pattern.compile(
        "(?i)^your\\s+opponent\\s+reveals?\\s+(?:his/her|his|her|their)\\s+hand,\\s+and\\s+" +
        "you\\s+select\\s+(?<count>\\d+)\\s+cards?\\s+for\\s+your\\s+opponent\\s+to\\s+discard" +
        "(?:\\s+from\\s+(?:his/her|his|her|their)\\s+hand)?[.!]?\\s*$"
    );

    /**
     * Matches "Your opponent reveals their hand. You may select 1 card from their hand.
     * If you do so, your opponent discards it and draws 1 card."
     * (24-046R Leech Bat, 25-042C Zidane — the discard sibling of
     * {@link #REVEAL_HAND_OPT_PICK_RFP_OPP_DRAW}, which removes the card from the game instead.)
     */
    static final Pattern REVEAL_HAND_OPT_PICK_DISCARD_OPP_DRAW = Pattern.compile(
        "(?i)Your\\s+opponent\\s+reveals?\\s+(?:his/her|his|her|their)\\s+hand[.!]\\s+" +
        "You\\s+may\\s+select\\s+1\\s+card\\s+(?:from|in)\\s+(?:his/her|his|her|their)\\s+hand[.!]\\s+" +
        "If\\s+you\\s+do\\s+so,\\s+your\\s+opponent\\s+discards?\\s+it\\s+and\\s+draws\\s+1\\s+card[.!]?"
    );
    /**
     * Matches "Your opponent reveals their hand. You may select 1 card from their hand.
     * If you do so, remove it from the game and your opponent draws 1 card."
     * (19-108L Zidane: optional select, you remove it, opponent draws.)
     *
     * <p>Group {@code excl} — a card type the selection may not be ("Select 1 card in their hand
     * <b>other than a Backup</b>", 11-133S Cait Sith); absent when the whole hand is eligible.
     */
    static final Pattern REVEAL_HAND_OPT_PICK_RFP_OPP_DRAW = Pattern.compile(
        "(?i)Your\\s+opponent\\s+reveals?\\s+(?:his/her|his|her|their)\\s+hand[.!]\\s+" +
        "You\\s+may\\s+select\\s+1\\s+card\\s+(?:from|in)\\s+(?:his/her|his|her|their)\\s+hand" +
        "(?:\\s+other\\s+than\\s+an?\\s+(?<excl>Forward|Backup|Monster|Summon))?[.!]\\s+" +
        "If\\s+you\\s+do\\s+so,\\s+remove\\s+it\\s+from\\s+(?:the\\s+)?game\\s+" +
        "and\\s+your\\s+opponent\\s+draws\\s+1\\s+card[.!]?"
    );
    /**
     * Matches "Your opponent removes N card(s) in his/her/their hand from the game."
     * (opponent chooses which cards — not random).  Group 1 — count.
     */
    static final Pattern OPPONENT_HAND_RFP = Pattern.compile(
        "(?i)Your\\s+opponent\\s+removes?\\s+(\\d+)\\s+cards?\\s+in\\s+" +
        "(?:his/her|his|her|their)\\s+hand\\s+from\\s+(?:the\\s+)?game[.!]?"
    );
    /** Matches "Remove all the cards in your opponent's Break Zone from the game." */
    static final Pattern REMOVE_ALL_OPP_BZ_FROM_GAME = Pattern.compile(
        "(?i)^remove\\s+all\\s+the\\s+cards\\s+in\\s+your\\s+opponent'?s\\s+Break\\s+Zone\\s+from\\s+(?:the\\s+)?game[.!]?\\s*$"
    );
    /**
     * Matches "[you may] remove [N|up to N|all the|any number of] [filters] in/from [whose] Break
     * Zone from the game" — the effect-position Break Zone removal, 20-008H Kefka's first sentence
     * and about twenty siblings.
     *
     * <p>Anchored at the start and read with {@code lookingAt()} so a trailing sentence stays
     * available to the caller: the family reaches this both bare and with a "Then, …" or "When you
     * do so, …" payoff hanging off it.
     *
     * <p>The filter phrase is captured whole rather than picked apart here. Spelling out element,
     * job, category, card-name, type and cost as alternating optional groups in one expression made
     * a regex that could match the same phrase several ways, and the corpus writes them in more
     * than one order ("Category MBM Characters", "Fire cards", "Job Warring Triad with different
     * names"). {@code ActionResolverState.tryParseRemoveFromBreakZoneFromGame} takes the phrase
     * apart in Java, which can also decline what it does not recognise — the "and/or" texts
     * (12-112L Selh'teus, 29-005L Cloud, 23-117L Chaos) name two filters and one selection, which
     * this engine's Break Zone selection cannot express.
     *
     * <ul>
     *   <li>{@code qty}     — "all the", "any number of", "up to N", "N", or absent for one</li>
     *   <li>{@code filters} — everything between the count and the zone phrase</li>
     *   <li>{@code zone}    — "your", "the", "your opponent's", "each player's"</li>
     * </ul>
     */
    /**
     * A tail after a Break Zone removal whose effect is sized by it — "When you do so, choose 1
     * Forward of cost equal to or less than the number of cards you removed. Break it." (12-076R
     * Exdeath), "Then, reveal … Play 1 Forward of cost equal to or less than the number of removed
     * cards among them …" (12-112L Selh'teus). Groups: {@code when} (present for "When you do so"),
     * {@code effect}; the count phrase itself is {@link #COST_UP_TO_NUMBER_REMOVED}.
     */
    static final Pattern REMOVED_COUNT_COST_TAIL = Pattern.compile(
        "(?i)^(?:(?<when>When\\s+you\\s+do\\s+so)|Then),\\s+(?<effect>.+)$", Pattern.DOTALL);
    /**
     * "cost equal to or less than the number of Elements among removed cards" — 18-074L Gilgamesh.
     * The Elements are counted once each across every card the removal took.
     */
    static final Pattern COST_UP_TO_NUMBER_OF_ELEMENTS_REMOVED = Pattern.compile(
        "(?i)cost\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+number\\s+of\\s+Elements\\s+among\\s+removed\\s+cards");
    /** "cost equal to or less than the number of cards you removed / removed cards". */
    static final Pattern COST_UP_TO_NUMBER_REMOVED = Pattern.compile(
        "(?i)cost\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+number\\s+of\\s+(?:cards\\s+you\\s+removed|removed\\s+cards)");
    static final Pattern REMOVE_FROM_BREAK_ZONE_FROM_GAME = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?remove\\s+" +
        "(?<qty>all\\s+the|all|any\\s+number\\s+of|up\\s+to\\s+\\d+|\\d+)?\\s*" +
        "(?<filters>.*?)\\s*" +
        "(?:in|from)\\s+(?<zone>your\\s+opponent'?s|your|the|each\\s+player'?s|either\\s+player'?s)" +
        // A selection rider printed after the zone rather than inside the filters — 12-076R
        // Exdeath's "…in your Break Zone, each of a different cost, from the game".
        "\\s+Break\\s+Zone(?:,\\s*(?<rider>each\\s+of\\s+a\\s+different\\s+(?:cost|Element)),?)?" +
        "\\s+from\\s+(?:the\\s+)?game[.!]?"
    );
    /**
     * Matches "[you may] remove any number of [Name] Counters from [Card]. When you do so, choose
     * [up to] the same number of [noun] as the [Name] Counters you removed. [effect]" — 20-008H
     * Kefka's end-of-turn burn.
     *
     * <p>One expression across both sentences on purpose. The generic
     * {@code WHEN_YOU_DO_SO_SEQUENCE} split resolves the halves independently, and the second half
     * is not an effect that can be resolved on its own: "the same number" is however many counters
     * the first half actually took off, a quantity that only exists inside the one resolution.
     *
     * <ul>
     *   <li>{@code counter} — the Counter's name, e.g. "Magic"</li>
     *   <li>{@code card}    — the card the counters come off, which has to be the printing card</li>
     *   <li>{@code noun}    — what the payoff chooses, e.g. "Forwards", "Forwards opponent controls"</li>
     *   <li>{@code tail}    — what the payoff then does to them, e.g. "Deal them 9000 damage."</li>
     * </ul>
     */
    static final Pattern REMOVE_ANY_COUNTERS_THEN_CHOOSE_SAME_NUMBER = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?remove\\s+any\\s+number\\s+of\\s+(?<counter>[A-Za-z][A-Za-z ]*?)\\s+" +
        "Counters?\\s+from\\s+(?<card>[^.!]+?)\\s*[.!]\\s*" +
        "(?:(?<when>When)|If)\\s+you\\s+do\\s+so,?\\s+choose\\s+(?:up\\s+to\\s+)?the\\s+same\\s+number\\s+of\\s+" +
        "(?<noun>.+?)\\s+as\\s+the\\s+(?<counter2>[A-Za-z][A-Za-z ]*?)\\s+Counters?\\s+you\\s+removed\\s*[.!]\\s*" +
        "(?<tail>\\S.*)$", Pattern.DOTALL
    );
    /**
     * Matches "[you may] discard any number of cards. When you do so, choose [up to] the same
     * number of [noun] as the discarded cards. [effect]" — 28-071H Yang.
     *
     * <p>The discard sibling of {@link #REMOVE_ANY_COUNTERS_THEN_CHOOSE_SAME_NUMBER}, and one
     * expression across both sentences for the same reason: "the same number" is however many
     * cards the player actually gave up, a quantity that exists only inside the one resolution, so
     * the generic {@code WHEN_YOU_DO_SO_SEQUENCE} split cannot express it.
     *
     * <ul>
     *   <li>{@code noun} — what the payoff chooses, e.g. "Forwards opponent controls"</li>
     *   <li>{@code tail} — what the payoff then does to them, e.g. "Deal them 9000 damage."</li>
     * </ul>
     */
    static final Pattern DISCARD_ANY_NUMBER_THEN_CHOOSE_SAME_NUMBER = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?discard\\s+any\\s+number\\s+of\\s+cards\\s*[.!]\\s*" +
        "(?:(?<when>When)|If)\\s+you\\s+do\\s+so,?\\s+choose\\s+(?:up\\s+to\\s+)?the\\s+same\\s+number\\s+of\\s+" +
        "(?<noun>.+?)\\s+as\\s+the\\s+discarded\\s+cards\\s*[.!]\\s*" +
        "(?<tail>\\S.*)$", Pattern.DOTALL
    );
    /**
     * Matches the counter payoff trailing a Break Zone removal: "Then, place N [Name] Counter(s) on
     * [Card] for each card you removed due to this ability." — 20-008H Kefka.
     *
     * <p>Read by the removal parser itself rather than by the generic "Then, …" chaining, because
     * the multiplier is how many cards <em>that</em> removal actually put out of the game. Nothing
     * a later {@code parse()} call produces can see that number: the running tally on the source
     * card is cumulative across every resolution, so a Kefka who enters the field twice would pay
     * out the first sweep's cards again on the second.
     */
    /**
     * "If N [or more] &lt;noun&gt; are removed from the game by this effect, &lt;effect&gt;." — the
     * other payoff that can trail a Break Zone removal, and the one that asks how much the removal
     * in front of it actually took. Ingrid 18-088R: "If 5 or more cards are removed from the game
     * by this effect, draw 1 card."
     *
     * <p>The count is the sentence's whole point, so it is read rather than assumed: without it
     * the tail is a bare "draw 1 card" that the chain will happily claim on its own and run
     * unconditionally, which is the failure this family keeps producing.
     *
     * <p>{@code noun} is captured but not honoured by every reader. Irvine 21-081L prints the same
     * sentence over a count of <em>Characters</em> rather than cards, and the removal primitive
     * reports how many cards it took and not what they were — so a reader with only that number
     * declines the Character form instead of answering it with the wrong one.
     *
     * <p>Groups: {@code count}, {@code ormore} (present only for "or more"), {@code noun},
     * {@code effect}.
     */
    static final Pattern IF_N_REMOVED_BY_THIS_EFFECT = Pattern.compile(
        "(?i)^[\\s.!]*If\\s+(?<count>\\d+)(?<ormore>\\s+or\\s+more)?\\s+(?<noun>cards?|Characters?)\\s+" +
        "(?:is|are)\\s+removed\\s+from\\s+the\\s+game\\s+by\\s+this\\s+effect,\\s*(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * "When you removed N or more cards, choose the same number of &lt;type&gt; as the cards you
     * removed this way. &lt;action&gt;." — 21-023L Ultimecia, whose selection is sized by the
     * removal in the sentence before it.
     *
     * <p>The count has to come from the removal at resolution time, which is why this belongs to
     * the removal parser rather than to a sentence after it. Split off, "choose the same number of
     * Characters" has no number to read and the chain claimed the whole ability through
     * {@code tryParseRemoveNamedFromGame} instead — reading "up to 5 Characters of cost 5 or more
     * in your Break Zone" as a card name to look for on the field, so nothing happened at all.
     *
     * <p>Groups: {@code threshold}, {@code type}, {@code action}, and {@code rest} for whatever
     * further sentences trail it.
     */
    static final Pattern WHEN_REMOVED_CHOOSE_SAME_NUMBER = Pattern.compile(
        "(?i)^[\\s.!]*When\\s+you\\s+removed?\\s+(?<threshold>\\d+)\\s+or\\s+more\\s+cards?,\\s*" +
        "choose\\s+the\\s+same\\s+number\\s+of\\s+(?<type>Characters?|Forwards?|Backups?|Monsters?)\\s+" +
        "as\\s+the\\s+cards\\s+you\\s+removed\\s+this\\s+way\\.\\s*" +
        "(?<action>[^.!]+[.!])\\s*(?<rest>.*)$",
        Pattern.DOTALL
    );
    static final Pattern THEN_PLACE_COUNTERS_PER_CARD_REMOVED = Pattern.compile(
        "(?i)^[\\s.!]*Then,?\\s+place\\s+(?<amount>\\d+)\\s+(?<counter>[A-Za-z][A-Za-z ]*?)\\s+" +
        "Counters?\\s+on\\s+(?<oncard>.+?)\\s+for\\s+each\\s+card\\s+you\\s+removed\\s+" +
        "due\\s+to\\s+this\\s+ability[.!]?\\s*$"
    );
    /**
     * Matches "Remove [CardName] from the game." The {@code the top …} guard keeps deck-top removals
     * ("Remove the top 4 cards of your deck from the game", Libroarian 8-084R) out: this pattern is
     * loose enough to read that phrase as a card name and would otherwise claim it first, quietly
     * removing nothing.
     *
     * <p>The {@code all} guard is the third of the same kind, against the sweeps. "Remove all the
     * Forwards from the game" (Shantotto 1-107L) describes a board rather than naming a card, and
     * this pattern read it as one: it searched the field for a card called "all the Forwards",
     * found none, and logged {@code [Warning] … not found on field} — a parse that reported success
     * and did nothing at all. The sweeps have their own anchored reader now
     * ({@link #REMOVE_ALL_FIELD_FROM_GAME}), placed ahead of this pattern in {@code parse()}; the
     * guard is what stops this one claiming any future printing of the shape back off it.
     */
    /**
     * 15-120H Mind Flayer: "Look at the top N cards of your opponent's deck. Remove 1 card among them
     * from the game and put the other to the bottom of your opponent's deck. You can cast the removed
     * card as though you owned it [without paying the cost] this turn." Anchored. Groups {@code n},
     * {@code free}.
     */
    static final Pattern LOOK_OPP_TOP_REMOVE_ONE_CASTABLE = Pattern.compile(
        "(?i)^Look\\s+at\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards\\s+of\\s+your\\s+opponent's\\s+deck[.!]\\s+" +
        "Remove\\s+1\\s+card\\s+among\\s+them\\s+from\\s+the\\s+game\\s+and\\s+put\\s+the\\s+others?\\s+" +
        "(?:cards?\\s+)?(?:at|on|to)\\s+the\\s+bottom\\s+of\\s+your\\s+opponent's\\s+deck[.!]\\s+" +
        "You\\s+can\\s+cast\\s+the\\s+removed\\s+card\\s+as\\s+though\\s+you\\s+owned\\s+it" +
        "(?<free>\\s+without\\s+paying\\s+the\\s+cost)?\\s+this\\s+turn[.!]?\\s*$"
    );
    static final Pattern REMOVE_NAMED_FROM_GAME = Pattern.compile(
        // Quantities and back-references are not names: "remove any number of Forwards in your
        // Break Zone … from the game" (12-076R), "Remove that Summon from the game after use"
        // (16-123L) each matched nothing and made the ability report as read. A count is not a name
        // either: 15-120H Mind Flayer's "Remove 1 card among them" removed a card named that.
        "(?i)Remove\\s+(?!(?:it|them|any|up\\s+to|that|this|those|these)\\b)(?!the\\s+top\\b)(?!all\\b)(?!\\d+\\s)" +
        "(?<named>.+?)\\s+from\\s+(?:the\\s+)?game[.!]?"
    );
    /** Matches "You may remove [CardName] from the game." — optional self-RFP. */
    /** 1-173C Mime's Element-naming sentence pair. Anchored end to end. */
    static final Pattern NAME_ELEMENT_SELF_BECOMES_UNTIL_EOT = Pattern.compile(
        "(?i)^name\\s+1\\s+Element\\s+other\\s+than\\s+Light\\s+and\\s+Dark\\.\\s+Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+" +
        "the\\s+Element\\s+of\\s+(?<name>.+?)\\s+becomes\\s+the\\s+named\\s+one[.!]?$"
    );
    /** "Add [Self] to your hand at the end of the turn." — 12-074H Argy. Anchored. */
    static final Pattern ADD_SELF_TO_HAND_AT_END_OF_TURN = Pattern.compile(
        "(?i)^add\\s+(?<name>.+?)\\s+to\\s+your\\s+hand\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?$"
    );
    /** "At the end of the turn, remove [Self] from the game." — 20-130L Zenos. Anchored. */
    static final Pattern REMOVE_SELF_AT_END_OF_TURN = Pattern.compile(
        "(?i)^at\\s+the\\s+end\\s+of\\s+(?:the|this)\\s+turn,\\s+remove\\s+(?<name>.+?)\\s+from\\s+the\\s+game[.!]?$"
    );
    static final Pattern YOU_MAY_REMOVE_NAMED_FROM_GAME = Pattern.compile(
        "(?i)^you\\s+may\\s+remove\\s+(?<name>.+?)\\s+from\\s+(?:the\\s+)?game[.!]?\\s*$"
    );
    /**
     * Matches "You may reveal 1 [Element] card from your hand."
     * Group {@code element} — the required element name.
     */
    static final Pattern YOU_MAY_REVEAL_ELEMENT_FROM_HAND = Pattern.compile(
        "(?i)^You\\s+may\\s+reveal\\s+1\\s+(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
        "\\s+card\\s+from\\s+your\\s+hand[.!]?\\s*$"
    );
    /** Matches "At the end of your opponent's turn, play [CardName] onto the field." */
    static final Pattern AT_END_OF_OPP_TURN_PLAY_NAMED_ONTO_FIELD = Pattern.compile(
        "(?i)^at\\s+the\\s+end\\s+of\\s+your\\s+opponent'?s\\s+turn,?\\s+play\\s+(?<name>.+?)\\s+onto\\s+the\\s+field[.!]?\\s*$"
    );

    // =========================================================================================
    // Source card to the field, Break Zone or deck
    // =========================================================================================
    /**
     * Matches "Play [CardName] onto the field at the end of the turn." — the delayed half of a
     * self-blink, where the card removed itself from the game in the preceding sentence
     * (Lightning 16-124H's Switch Schemata). The card is played back from the RFG zone, so this
     * must be reached ahead of {@link #PLAY_SOURCE_ONTO_FIELD_PATTERN}, whose Break-Zone-origin
     * reading would fire immediately and from the wrong zone.
     */
    static final Pattern PLAY_NAMED_ONTO_FIELD_AT_END_OF_TURN = Pattern.compile(
        "(?i)^play\\s+(?<name>.+?)\\s+onto\\s+the\\s+field\\s+at\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?\\s*$"
    );
    /**
     * Matches "Remove [Self] from the game. Then, play [Self] onto the field [dull]." — the
     * immediate self-blink of Lightning 4-115L, as against the delayed
     * {@link #PLAY_NAMED_ONTO_FIELD_AT_END_OF_TURN} form of Lightning 16-124H.
     *
     * <p>Both sentences must be claimed together. Split apart they compose cleanly — neither
     * refers back with a pronoun, so the independent-sentence rule accepts them — and the second
     * then resolves through {@link #PLAY_SOURCE_ONTO_FIELD_PATTERN}, which reads the Break Zone.
     * The card is in the RFG zone by then, so the replay silently finds nothing.
     *
     * <p>Also 9-106R Ghis's "remove Ghis from the game. If you do so, return Ghis onto the field
     * dull, then remove the top 3 cards of your deck from the game." Read whole for the same
     * reason: {@code RemoveTopOfDeckFromGame} find()s the tail and the return was dropped, leaving
     * Ghis removed for good.
     *
     * <p>Groups: {@code name} and {@code name2} — both must equal the source's name;
     * {@code ifDoSo} — non-null for "If you do so,", which gates the return on the removal;
     * {@code dull} — non-null when the card returns dull; {@code rest} — what ", then" adds.
     */
    static final Pattern REMOVE_SELF_THEN_PLAY_SELF_ONTO_FIELD = Pattern.compile(
        "(?i)^Remove\\s+(?<name>.+?)\\s+from\\s+(?:the\\s+)?game[.!]\\s+(?:Then,?\\s+|(?<ifDoSo>If\\s+you\\s+do\\s+so,\\s+))?" +
        "(?:play|return)\\s+(?<name2>.+?)\\s+onto\\s+(?:the\\s+)?field(?:\\s+(?<dull>dull))?" +
        "(?:,\\s+then,?\\s+(?<rest>.+?))?[.!]?\\s*$"
    );
    /** Matches "Break [CardName]." — used when the source card breaks itself. */
    static final Pattern BREAK_SOURCE_CARD = Pattern.compile(
        "(?i)^break\\s+(?<name>.+?)[.!]?$"
    );
    /** Matches "put [CardName] into the Break Zone[.!]?" where CardName is the source card. */
    static final Pattern PUT_SOURCE_INTO_BREAK_ZONE = Pattern.compile(
        "(?i)^put\\s+(?<name>.+?)\\s+into\\s+the\\s+Break\\s+Zone[.!]?$"
    );
    /**
     * "you may put [CardName] into the Break Zone. When you do so, [effect]"
     * Prompts the player; if they choose to break the source card, the follow-up effect fires.
     * Groups: {@code name} — card name (must equal source); {@code effect} — the conditional effect.
     */
    static final Pattern YOU_MAY_PUT_SELF_TO_BZ_WHEN_DO_SO = Pattern.compile(
        "(?i)^you\\s+may\\s+put\\s+(?<name>.+?)\\s+into\\s+the\\s+Break\\s+Zone[.!]?\\s+" +
        "When\\s+you\\s+do\\s+so,\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * "[you may] put N [type] you control into the Break Zone. If you do so, [effect]" — Ardyn
     * 20-001R, whose whole enter-the-field ability hangs off a price the player may decline.
     *
     * <p>The sibling of {@link #YOU_MAY_PUT_SELF_TO_BZ_WHEN_DO_SO}, which spends the source card
     * itself. This one spends other cards the player controls, so it needs a count and a type
     * where that one needed only a name — and "If you do so" rather than "When you do so", the
     * wording this shape is printed with.
     *
     * <p>The leading "you may" is <b>optional</b> because the auto-ability parser has already eaten
     * it by the time an effect reaches here: it records the choice as {@link AutoAbility#youMay()}
     * and hands on the text from "put". Accepting both spellings keeps the pattern usable from
     * either side of that strip.
     *
     * <p>Group {@code effect} is handed back to {@link ActionResolver#parse}, so whatever the card
     * buys is supported exactly as far as it would be on its own. Ardyn's is a flip-until-play
     * that already parsed; only the price in front of it did not.
     */
    static final Pattern PUT_OWN_TYPE_TO_BZ_IF_DO_SO = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?put\\s+(?<count>\\d+)\\s+" +
        "(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control\\s+" +
        "into\\s+the\\s+Break\\s+Zone[.!]?\\s+" +
        "If\\s+you\\s+do\\s+so,\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * Matches Bhunivelze 24-033L end to end: an "any number" sacrifice whose size is then the
     * scaling term for both halves of what follows — the opponent hands over that many Forwards
     * and discards that many cards.
     *
     * <p>The count is variable, so this is not {@link #PUT_OWN_TYPE_TO_BZ_IF_DO_SO} with a wider
     * quantifier: that one buys a fixed-price effect and tells it nothing, while here every later
     * clause reads the price back.
     *
     * <p><b>Anchored deliberately, and the only printing of this wording in the corpus.</b> Under
     * {@code find()} the trailing sentence alone is a clean {@link #OPPONENT_DISCARD} match, which
     * is exactly what claimed this card before: the sacrifice, the opponent's selection and both
     * "for each" terms all dropped, and a board-emptying Legend resolved as a flat "your opponent
     * discards 1 card". Both "for each" clauses must be read for the count to mean anything, so
     * nothing here is worth matching in part.
     */
    static final Pattern PUT_ANY_NUMBER_TO_BZ_OPP_SELECTS_AND_DISCARDS = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?put\\s+any\\s+number\\s+of\\s+" +
        "(?<types>Forwards?\\s+and/or\\s+Monsters?|Forwards?|Monsters?|Characters?)\\s+" +
        "you\\s+control\\s+into\\s+the\\s+Break\\s+Zone[.!]?\\s+" +
        "When\\s+you\\s+do\\s+so,\\s+your\\s+opponent\\s+selects\\s+1\\s+Forward\\s+" +
        "they\\s+control\\s+for\\s+each\\s+Character\\s+you\\s+put\\s+into\\s+the\\s+" +
        "Break\\s+Zone\\s+by\\s+this\\s+effect\\s*\\(select\\s+as\\s+many\\s+as\\s+possible\\)[.!]?\\s+" +
        "Put\\s+them\\s+into\\s+the\\s+Break\\s+Zone[.!]?\\s+" +
        "Your\\s+opponent\\s+discards\\s+1\\s+card\\s+for\\s+each\\s+Character\\s+you\\s+put\\s+" +
        "into\\s+the\\s+Break\\s+Zone\\s+by\\s+this\\s+effect[.!]?$",
        Pattern.DOTALL
    );
    /**
     * Matches "If your opponent doesn't control [any] Forwards, put [CardName] into the Break Zone."
     * Group {@code name} — the card name that goes to the Break Zone (must equal source name).
     */
    static final Pattern IF_OPP_NO_FORWARDS_PUT_TO_BREAK_ZONE = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+(?:doesn'?t|does\\s+not)\\s+control\\s+(?:any\\s+)?Forwards?," +
        "\\s+put\\s+(?<name>.+?)\\s+into\\s+the\\s+Break\\s+Zone[.!]?$"
    );
    /**
     * Matches "If either player doesn't control [any] Forwards, put [CardName] into the Break Zone."
     * Fires if either the controller or their opponent has zero Forwards.
     * Group {@code name} — the card name that goes to the Break Zone (must equal source name).
     */
    static final Pattern IF_EITHER_PLAYER_NO_FORWARDS_PUT_SOURCE_TO_BZ = Pattern.compile(
        "(?i)^If\\s+either\\s+player\\s+(?:doesn'?t|does\\s+not)\\s+control\\s+(?:any\\s+)?Forwards?," +
        "\\s+put\\s+(?<name>.+?)\\s+into\\s+the\\s+Break\\s+Zone[.!]?$"
    );
    /**
     * "If you have received N points of damage, put [CardName] into the Break Zone."
     * Fires when the controlling player's damage zone reaches the threshold.
     * Group {@code points} — the damage count threshold; {@code name} — the card name (must equal source).
     */
    static final Pattern IF_SELF_DAMAGE_POINTS_PUT_TO_BREAK_ZONE = Pattern.compile(
        "(?i)^If\\s+you\\s+have\\s+received\\s+(?<points>\\d+)\\s+points?\\s+of\\s+damage," +
        "\\s+put\\s+(?<name>.+?)\\s+into\\s+the\\s+Break\\s+Zone[.!]?\\s*$"
    );
    /** Matches "break the blocking Forward[.!]?" — fires during "is blocked" triggers. */
    static final Pattern BREAK_BLOCKING_FORWARD = Pattern.compile(
        "(?i)^break\\s+the\\s+blocking\\s+Forward[.!]?$"
    );
    /**
     * Matches "deal the blocking Forward N damage[.!]?" — 2-013C Ninja, the damage twin of
     * {@link #BREAK_BLOCKING_FORWARD} and fired by the same "is blocked" trigger. Group
     * {@code amount}.
     *
     * <p>"The blocking Forward" is not a choice: it is the one Forward that blocked this attack,
     * which only the block event knows. That is why this is a distinct pattern rather than a member
     * of the "Choose 1 blocking Forward. Deal it N damage." family (21-029R Squall), where the
     * player picks among several.
     *
     * <p>Fully anchored and matched with {@code matches()}: Yuffie 25-049C prints a longer sentence
     * ending in the same phrase ("deal 4000 damage for each Shuriken Counter … to the blocking
     * Forward"), and a {@code find()} on a loose pattern would take a fixed amount out of a
     * scaling one.
     */
    static final Pattern DAMAGE_BLOCKING_FORWARD = Pattern.compile(
        "(?i)^deal\\s+the\\s+blocking\\s+Forward\\s+(?<amount>\\d+)\\s+damage[.!]?$"
    );
    /**
     * Matches 25-049C Yuffie's "deal N damage for each [Name] Counter placed on [Self] to the
     * blocking Forward. Then, remove all [Name] Counters from [Self]." — the counter-scaled twin of
     * {@link #DAMAGE_BLOCKING_FORWARD}, and the corpus's only printing of either half.
     * Groups: {@code perunit}, {@code counterName}, {@code counterTarget}, {@code removeName},
     * {@code removeTarget}.
     *
     * <p>Both halves are in one pattern, and it is anchored end to end, because they have to be
     * understood together or not at all. Left to the general chain the sentence was claimed by
     * {@link #REMOVE_ALL_COUNTERS}, which is unanchored and found its clause in the tail — so
     * Yuffie wiped the counters her attack trigger had banked and dealt nothing. The damage is the
     * point of the ability and the removal is its price; reading only the price is strictly worse
     * than leaving the whole thing unread.
     *
     * <p>The counter name and the card appear twice over, and the caller requires both pairs to
     * agree: a sentence that scaled off one counter and cleared another would be something this
     * cannot express.
     */
    static final Pattern DAMAGE_BLOCKING_FORWARD_PER_COUNTER_THEN_CLEAR = Pattern.compile(
        "(?i)^deal\\s+(?<perunit>\\d+)\\s+damage\\s+for\\s+each\\s+(?<counterName>.+?)\\s+Counters?\\s+" +
        "placed\\s+on\\s+(?<counterTarget>.+?)\\s+to\\s+the\\s+blocking\\s+Forward[.!]\\s+" +
        "Then,?\\s+remove\\s+all\\s+(?<removeName>.+?)\\s+Counters?\\s+from\\s+(?<removeTarget>[^.!,]+?)[.!]?$",
        Pattern.DOTALL
    );
    /** Matches "Break the Forward that blocks [Name][.!]?" — group {@code name}. */
    static final Pattern BREAK_FORWARD_THAT_BLOCKS_CARD = Pattern.compile(
        "(?i)^Break\\s+the\\s+Forward\\s+that\\s+blocks?\\s+(?<name>[^.!]+?)[.!]?$"
    );
    /**
     * Matches "Choose 1 card with EX Burst in your Damage Zone. You may trigger its EX Burst effect."
     * with an optional trailing parenthetical rules note.
     */
    static final Pattern CHOOSE_EX_BURST_FROM_DAMAGE_ZONE = Pattern.compile(
        "(?i)choose\\s+1\\s+card\\s+with\\s+EX\\s+Burst\\s+in\\s+your\\s+Damage\\s+Zone[.,]?\\s+" +
        "You\\s+may\\s+trigger\\s+its\\s+EX\\s+Burst\\s+effect[.!]?" +
        "(?:\\s*\\([^)]+\\))?"
    );
    /**
     * Matches the Leviathan/Larsa/Strago Damage-Zone-swap pattern:
     * "Choose 1 card in your Damage Zone. Add it to your hand [and draw 1 card]. [Then,]
     *  Put 1 card from your hand into the Damage Zone (its EX Burst effect will not trigger)."
     * Group {@code draw} — present when the variant draws 1 card between the two halves.
     */
    static final Pattern DAMAGE_ZONE_SWAP_PATTERN = Pattern.compile(
        "(?i)^choose\\s+1\\s+card\\s+in\\s+your\\s+Damage\\s+Zone\\.\\s+" +
        "Add\\s+it\\s+to\\s+your\\s+hand(?<draw>\\s+and\\s+draw\\s+1\\s+card)?\\.\\s+" +
        "(?:Then,?\\s+)?Put\\s+1\\s+card\\s+from\\s+your\\s+hand\\s+into\\s+the\\s+Damage\\s+Zone" +
        "\\s*\\([^)]*\\)\\.?\\s*$"
    );
    /**
     * Matches "Remove the top [N cards / card] of your deck from the game[ until there are only M
     * cards left in the deck]." Group {@code count} — number of cards (absent means 1); group
     * {@code left} — the "until" floor (24-014H Bahamut), which makes the count whatever is above it.
     */
    static final Pattern REMOVE_TOP_OF_DECK_FROM_GAME = Pattern.compile(
        "(?i)Remove\\s+the\\s+top\\s+(?:(?<count>\\d+)\\s+cards?|card)\\s+of\\s+your\\s+deck\\s+from\\s+(?:the\\s+)?game" +
        "(?:\\s+until\\s+there\\s+(?:are|is)\\s+only\\s+(?<left>\\d+)\\s+cards?\\s+left\\s+in\\s+(?:the|your)\\s+deck)?\\.?"
    );
    /**
     * "Your opponent removes the top [card | N cards] of their deck from the game." — 30-011R Blank,
     * and 30-103L Ultima Weapon's last sentence. The opposing mirror of
     * {@link #REMOVE_TOP_OF_DECK_FROM_GAME}. Anchored end to end: 12-018H Lani's "… face down" and
     * 16-048H Zidane's "… You can cast it …" go on to make the card castable, which is
     * {@link #OPP_RFP_TOPDECK_CASTABLE}'s effect, not this one. Group {@code count}, absent for 1.
     */
    static final Pattern OPP_REMOVES_TOP_OF_DECK_FROM_GAME = Pattern.compile(
        "(?i)^\\s*Your\\s+opponent\\s+removes\\s+the\\s+top\\s+(?:(?<count>\\d+)\\s+cards|card)\\s+of\\s+their\\s+deck" +
        "\\s+from\\s+the\\s+game[.!]?\\s*$"
    );
    /**
     * Matches "Remove the top [N cards|card] of your deck from the game. You can cast [it|them] [at
     * any time you could normally cast [it|them]] this turn. [The cost required to cast it is
     * reduced by M (it cannot become 0).]" — 29-008L Zidane and 18-030H Physalis (2 cards),
     * 25-034L Lenne (1), 17-040C Mog (XIII-2) (1, with the discount).
     *
     * <p>The removal and the permission are one effect. {@link #REMOVE_TOP_OF_DECK_FROM_GAME}
     * matches with {@code find()} and stops at the first full stop, so all four printings removed
     * their cards and then dropped the only sentence that makes the removal worth anything — the
     * cards went to the removed-from-game zone and could never be cast.
     *
     * <p>Anchored at the start but <em>not</em> at the end, which is the exception the fail-closed
     * rule allows for: 18-030H Physalis carries "You can only use this ability during your turn and
     * only once per turn" on the same string, and {@code parse()} — unlike
     * {@code matchedPatternName()} — is handed that restriction rather than a stripped text. Of the
     * four printings none states anything else after the clauses read here, so nothing is dropped
     * by tolerating a tail.
     *
     * <p>The sentence terminators after the permission and the discount are optional because
     * {@code fullDescription} strips trailing punctuation along with the use-restriction sentences
     * it removes, so the text that chain sees ends a character short of the one {@code parse()}
     * gets. Requiring them dropped this pattern's description back to the bare removal it replaces.
     *
     * <p>Groups: {@code count} (absent means 1), {@code reduction} and {@code floor} — the latter
     * present for Mog's "(it cannot become 0)" — and {@code cat}, 30-031C Mog (XIII-2)'s "If it is
     * a Category XIII card, you can cast it …": the card is removed whatever it is, and castable
     * only if it is of the Category.
     */
    static final Pattern REMOVE_TOP_OF_DECK_RFG_CASTABLE_THIS_TURN = Pattern.compile(
        "(?i)^\\s*Remove\\s+the\\s+top\\s+(?:(?<count>\\d+)\\s+cards?|card)\\s+of\\s+your\\s+deck\\s+" +
        "from\\s+(?:the\\s+)?game[.!]\\s+" +
        "(?:If\\s+it\\s+is\\s+an?\\s+Category\\s+(?<cat>\\S+)\\s+card,\\s+)?" +
        "You\\s+can\\s+cast\\s+(?:it|them)\\s+" +
        "(?:at\\s+any\\s+time\\s+you\\s+could\\s+normally\\s+cast\\s+(?:it|them)\\s+)?this\\s+turn[.!]?" +
        "(?:\\s+The\\s+cost\\s+required\\s+to\\s+cast\\s+(?:it|them)\\s+is\\s+reduced\\s+by\\s+" +
        "(?<reduction>\\d+)\\s*(?<floor>\\(it\\s+cannot\\s+become\\s+0\\))?[.!]?)?"
    );

    // =========================================================================================
    // Reveal the top of the deck: remove, damage, play
    // =========================================================================================
    /**
     * Matches "Reveal the top N cards of your deck. Remove 1 [Category X] card among them from the
     * game and [return the other cards|put the other] to the bottom of your deck [in any order].
     * You can cast it at any time you could normally cast it this turn. [The cost required to cast
     * it is reduced by M.]" — Snow 18-109C (Category filter), Warrior of Light 20-004C (neither
     * option), Helena Leonis 22-052H (singular rest clause and a discount).
     *
     * <p>Helena's two-card reveal leaves exactly one card over, which is why her printing says "the
     * other" and skips "in any order" — with one card there is no order to choose. Both wordings
     * describe the same arrangement, so they share a parser rather than the singular form getting
     * one of its own.
     *
     * <p>Must precede {@code tryParseRemoveNamedFromGame} in all three chains. That parser matches
     * with {@code find()} on a lazy name group, so it claims this text off its middle clause with
     * {@code named = "1 Category XIII card among them"} — a card name that is on nobody's field, so
     * the ability parsed and then did nothing at all.
     * Groups: {@code reveal}, {@code category} (optional), {@code reduction} (optional).
     */
    static final Pattern REVEAL_TOP_N_RFG_ONE_CASTABLE_REST_BOTTOM = Pattern.compile(
        "(?i)^Reveal\\s+the\\s+top\\s+(?<reveal>\\d+)\\s+cards?\\s+of\\s+your\\s+deck\\.\\s+" +
        "Remove\\s+1\\s+(?:Category\\s+(?<category>[A-Za-z0-9\\-]+)\\s+)?card\\s+among\\s+them\\s+" +
        "from\\s+the\\s+game\\s+and\\s+(?:return\\s+the\\s+other\\s+cards?|put\\s+the\\s+other)\\s+" +
        "to\\s+the\\s+bottom\\s+of\\s+your\\s+deck(?:\\s+in\\s+any\\s+order)?\\.\\s+" +
        "You\\s+can\\s+cast\\s+it\\s+at\\s+any\\s+time\\s+you\\s+could\\s+normally\\s+cast\\s+it\\s+this\\s+turn[.!]?" +
        "(?:\\s+The\\s+cost\\s+required\\s+to\\s+cast\\s+it\\s+is\\s+reduced\\s+by\\s+(?<reduction>\\d+)[.!]?)?\\s*$"
    );
    /**
     * Matches the compound followup "Remove the top card of your deck from the game.
     * Deal it/them N damage for each CP required to play/cast the removed card."
     * Group {@code base} — damage per CP.
     */
    static final Pattern FOLLOWUP_RFP_TOP_DECK_AND_DAMAGE_PER_CP = Pattern.compile(
        "(?i)Remove\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck\\s+from\\s+(?:the\\s+)?game\\.\\s+" +
        "Deal\\s+(?:it|them)\\s+(?<base>\\d+)\\s+damage\\s+for\\s+each\\s+CP\\s+required\\s+to\\s+(?:play|cast)\\s+the\\s+removed\\s+card[.!]?"
    );
    /**
     * Matches the compound followup "Remove the top card of your deck from the game. If the removed
     * card is a Forward, break it. If not, deal it N damage." — the break / damage both apply to the
     * Forward chosen by the preceding "Choose 1 Forward" header ({@code it}).
     * Group {@code dmg} — damage dealt when the removed card is not a Forward.
     */
    static final Pattern FOLLOWUP_RFP_TOP_DECK_IF_FORWARD_BREAK_ELSE_DAMAGE = Pattern.compile(
        "(?i)Remove\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck\\s+from\\s+(?:the\\s+)?game\\.\\s+" +
        "If\\s+the\\s+removed\\s+card\\s+is\\s+a\\s+Forward,?\\s+break\\s+it\\.\\s+" +
        "If\\s+not,?\\s+deal\\s+it\\s+(?<dmg>\\d+)\\s+damage[.!]?"
    );
    /**
     * Vorpal Bunny 28-091R: "Put the top card of your deck into the Break Zone. If the card put into
     * the Break Zone is not a [Type], break the chosen Forward." The mill half is the same wording
     * {@link #CANCEL_CHOSEN_MILL_TOP_IF_NOT_TYPE} reads for Siren (V), but the mismatch buys an
     * effect on the chosen Forward here rather than cancelling the selection that named it.
     * Group {@code type} — the card type the milled card must miss for the break to happen.
     *
     * <p>Anchored end to end: split at the ". ", the first sentence reads as a bare mill and the
     * second as an unconditional break, which is strictly stronger than the printing.
     */
    static final Pattern FOLLOWUP_MILL_TOP_DECK_IF_NOT_TYPE_BREAK_CHOSEN = Pattern.compile(
        "(?i)^Put\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck\\s+into\\s+the\\s+Break\\s+Zone\\.\\s+" +
        "If\\s+the\\s+card\\s+put\\s+into\\s+the\\s+Break\\s+Zone\\s+is\\s+not\\s+an?\\s+" +
        "(?<type>Forward|Backup|Monster|Summon)s?,?\\s+" +
        "break\\s+the\\s+chosen\\s+(?:Forward|Backup|Monster|Character)s?[.!]?\\s*$"
    );
    /**
     * Matches the compound followup "Reveal the top N cards of your deck.
     * Deal it/them M damage for each CP required to play/cast the revealed cards.
     * Add all the revealed cards to your hand."
     * Groups: {@code n} — card count, {@code base} — damage per CP.
     */
    static final Pattern FOLLOWUP_REVEAL_TOP_N_DAMAGE_PER_CP_ADD_ALL_TO_HAND = Pattern.compile(
        "(?i)Reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck\\.\\s+" +
        "Deal\\s+(?:it|them)\\s+(?<base>\\d+)\\s+damage\\s+for\\s+each\\s+CP\\s+required\\s+to\\s+(?:play|cast)\\s+the\\s+revealed\\s+cards?\\.\\s+" +
        "Add\\s+all\\s+(?:the\\s+)?revealed\\s+cards?\\s+to\\s+your\\s+hand[.!]?"
    );
    /**
     * Matches the compound followup "Remove them from the game. If these cards are of the
     * same card type, also draw N card(s)." — the whole followup, read with {@code matches()}.
     * Group {@code count} — number of cards to draw.
     */
    static final Pattern FOLLOWUP_RFP_IF_SAME_TYPE_DRAW = Pattern.compile(
        "(?i)^Remove\\s+them\\s+from\\s+(?:the\\s+)?game[.!]?\\s+" +
        "If\\s+these\\s+cards?\\s+are\\s+of\\s+the\\s+same\\s+card\\s+type,?\\s+" +
        "(?:also\\s+)?draw\\s+(?<count>\\d+)\\s+cards?[.!]?"
    );
    /**
     * "Remove them from the game. If there are N or more different Elements among them, [effect]."
     * — 30-021H Gestahlian Empire Cid; every Element of a Multi-Element card counts (his FAQ).
     * The sibling of {@link #FOLLOWUP_RFP_IF_SAME_TYPE_DRAW}, read whole. Groups {@code min},
     * {@code effect}.
     */
    static final Pattern FOLLOWUP_RFP_IF_N_DIFFERENT_ELEMENTS = Pattern.compile(
        "(?i)^Remove\\s+them\\s+from\\s+(?:the\\s+)?game[.!]?\\s+" +
        "If\\s+there\\s+are\\s+(?<min>\\d+)\\s+or\\s+more\\s+different\\s+Elements\\s+among\\s+them,\\s*" +
        "(?<effect>[^.!]+[.!]?)$"
    );
    /** The rider of {@link #FOLLOWUP_RFP_IF_N_DIFFERENT_ELEMENTS} inside its whole ability. Group {@code min}. */
    static final Pattern PICKS_NEED_N_ELEMENTS = Pattern.compile(
        "(?i)\\bIf\\s+there\\s+are\\s+(?<min>\\d+)\\s+or\\s+more\\s+different\\s+Elements\\s+among\\s+them,");
    /**
     * Matches the compound followup "Reveal the top N cards of your deck.
     * For each Job [Job] revealed this way, deal it M damage.
     * Then, place the revealed cards at the bottom of your deck in any order."
     * Groups: {@code n} — card count, {@code job} — job name, {@code dmg} — damage per match.
     */
    static final Pattern FOLLOWUP_REVEAL_TOP_N_JOB_DEAL_DMG_PLACE_BOTTOM = Pattern.compile(
        "(?i)Reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "For\\s+each\\s+(?:Job\\s+)?(?<job>.+?)\\s+revealed\\s+this\\s+way,?\\s+" +
        "deal\\s+it\\s+(?<dmg>\\d+)\\s+damage[.!]?\\s+" +
        "(?:Then,?\\s+)?[Pp]lace\\s+the\\s+revealed\\s+cards?\\s+at\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?"
    );
    /**
     * Matches the compound followup "Reveal the top N cards of your deck. Shuffle the revealed
     * cards and return them to the bottom of your deck. If you have a Job [Job] among them, deal
     * it M damage." — 9-004C Ace, the corpus's only printing.
     *
     * <p>The flat twin of {@link #FOLLOWUP_REVEAL_TOP_N_JOB_DEAL_DMG_PLACE_BOTTOM} above: that one
     * pays M <em>per</em> match and this one pays M once if there is at least one, so the two
     * cannot share a branch even though they ask the deck the same question. The disposal is also
     * printed in the other position — before the condition here, after it there — which is the
     * other reason this needs a pattern of its own rather than an optional arm of that one.
     *
     * <p>Read off the <em>whole</em> followup, like its sibling. Ace's sentence is one effect
     * spread over three, and the choose chain's ". " split pulls it apart: the reveal becomes an
     * unreadable primary and the condition is left in a secondary where the damage arms scan with
     * {@code find()}. He reported "ChooseCharacter / ? + Damage" — a description claiming a burn
     * the card only owes when the reveal earns it.
     *
     * <p>Groups: {@code n} — cards revealed; {@code job} — the Job looked for; {@code dmg} — the
     * damage dealt to the already-chosen Forward when at least one is found.
     */
    static final Pattern FOLLOWUP_REVEAL_TOP_N_SHUFFLE_BOTTOM_IF_JOB_DAMAGE = Pattern.compile(
        "(?i)Reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Shuffle\\s+the\\s+revealed\\s+cards?\\s+and\\s+return\\s+them\\s+to\\s+the\\s+bottom\\s+" +
        "of\\s+(?:your|the)\\s+deck[.!]?\\s+" +
        "If\\s+you\\s+have\\s+(?:an?\\s+)?(?:Job\\s+)?(?<job>.+?)\\s+among\\s+them,?\\s+" +
        "deal\\s+it\\s+(?<dmg>\\d+)\\s+damage[.!]?"
    );
    /**
     * Matches the compound followup "Reveal the top N cards of your deck. Add 1 card among them
     * to your hand and return the other cards to the bottom of your deck in any order. If you
     * added a Forward to your hand, deal the chosen Forward damage equal to the power of the
     * added Forward." — 23-064R Golem.
     *
     * <p>Read whole rather than left to the followup's ". " split: the amount is a property of
     * the card the first two sentences put into hand, so neither half means anything alone. The
     * unqualified reveal in the middle is also exactly the wording
     * {@link #LOOK_TOP_DECK_ADD_TO_HAND_REST_BOTTOM} claims, which would run the reveal and drop
     * the burn.
     * Groups: {@code verb} — "Reveal" or "Look at"; {@code n} — how many cards.
     */
    static final Pattern FOLLOWUP_REVEAL_ADD_TO_HAND_IF_FORWARD_DAMAGE_ADDED_POWER = Pattern.compile(
        "(?i)^\\s*(?<verb>Look\\s+at|Reveal)\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Add\\s+1\\s+card\\s+among\\s+them\\s+to\\s+your\\s+hand\\s+and\\s+" +
        "return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck\\s+in\\s+any\\s+order[.!]?\\s+" +
        "If\\s+you\\s+added\\s+a\\s+Forward\\s+to\\s+your\\s+hand,\\s+" +
        "deal\\s+the\\s+chosen\\s+Forward\\s+damage\\s+equal\\s+to\\s+the\\s+power\\s+of\\s+the\\s+added\\s+Forward[.!]?\\s*$"
    );
    /** Matches "Shuffle your deck." */
    static final Pattern SHUFFLE_DECK = Pattern.compile(
        "(?i)Shuffle\\s+your\\s+deck\\.?"
    );
    /**
     * 26-067H Eiko's tail: "Then, shuffle your deck and reveal the top 4 cards of your deck. Cast up
     * to 1 Summon among them without paying the cost and put the rest of the cards into the Break
     * Zone." Anchored end to end: {@link #SHUFFLE_DECK} matches its opening under {@code find()},
     * and read that way the shuffle ran and the reveal and free cast were dropped.
     */
    static final Pattern SHUFFLE_THEN_REVEAL_TOP_CAST_SUMMON_FREE_REST_BZ = Pattern.compile(
        "(?i)^(?:Then,?\\s+)?shuffle\\s+your\\s+deck\\s+and\\s+reveal\\s+the\\s+top\\s+(?<count>\\d+)\\s+" +
        "cards?\\s+of\\s+your\\s+deck[.!]\\s+Cast\\s+up\\s+to\\s+1\\s+Summon\\s+among\\s+them\\s+" +
        "without\\s+paying\\s+the\\s+cost\\s+and\\s+put\\s+the\\s+rest\\s+of\\s+the\\s+cards\\s+into\\s+" +
        "the\\s+Break\\s+Zone[.!]?\\s*$"
    );
    /**
     * "Shuffle your deck, then &lt;effect&gt;" — 16-020L Luso — or "Shuffle your deck. Then, &lt;effect&gt;"
     * — 23-070H Hythlodaeus. Anchored end to end: {@link #SHUFFLE_DECK} alone matches with find()
     * and would take the shuffle while dropping the rest. Group {@code rest} is the effect that
     * follows.
     */
    static final Pattern SHUFFLE_DECK_THEN = Pattern.compile(
        "(?i)^Shuffle\\s+your\\s+deck[,.]?\\s+then,?\\s+(?<rest>.+)$",
        Pattern.DOTALL
    );
    /** Matches "Its auto-ability will not trigger." — suppresses ETF auto-abilities for the played card. */
    static final Pattern ITS_AUTO_ABILITY_WILL_NOT_TRIGGER = Pattern.compile(
        "(?i)Its\\s+auto-ability\\s+will\\s+not\\s+trigger\\.?"
    );
    /** Matches "Play it onto the field" or "Play them onto the field". */
    static final Pattern FOLLOWUP_PLAY_ONTO_FIELD = Pattern.compile(
        "(?i)Play\\s+(?:it|them)\\s+onto\\s+(?:the\\s+)?field"
    );
    /**
     * "If the total of their power is N, play them onto the field." — 15-012H Faris, behind a choice
     * of up to 2 Forwards in the Break Zone. Anchored: {@link #FOLLOWUP_PLAY_ONTO_FIELD}'s find()
     * read the play alone and dropped the condition. Groups {@code total}, {@code dull}.
     */
    static final Pattern FOLLOWUP_IF_TOTAL_POWER_PLAY_ONTO_FIELD = Pattern.compile(
        "(?i)^If\\s+the\\s+total\\s+of\\s+their\\s+power\\s+is\\s+(?<total>\\d+),\\s*" +
        "play\\s+them\\s+onto\\s+(?:the\\s+)?field(?<dull>\\s+dull)?[.!]?$"
    );
    /**
     * "If its cost is equal to the total cost of the 2 cards removed from the game, play it onto the
     * field." — 11-089C Gadgeteer, whose cost removes itself and 1 Backup. Anchored for the reason
     * {@link #FOLLOWUP_IF_TOTAL_POWER_PLAY_ONTO_FIELD} is.
     */
    static final Pattern FOLLOWUP_PLAY_IF_COST_IS_TOTAL_REMOVED = Pattern.compile(
        "(?i)^If\\s+its\\s+cost\\s+is\\s+equal\\s+to\\s+the\\s+total\\s+cost\\s+of\\s+the\\s+(?:\\d+\\s+)?" +
        "cards?\\s+removed\\s+from\\s+the\\s+game,\\s*play\\s+it\\s+onto\\s+the\\s+field[.!]?$"
    );
    /** The gate {@link #FOLLOWUP_PLAY_IF_COST_IS_TOTAL_REMOVED} opens with, inside a whole "choose …" text. */
    static final Pattern PLAY_IF_COST_IS_TOTAL_REMOVED = Pattern.compile(
        "(?i)\\bif\\s+its\\s+cost\\s+is\\s+equal\\s+to\\s+the\\s+total\\s+cost\\s+of\\s+the\\s+(?:\\d+\\s+)?" +
        "cards?\\s+removed\\s+from\\s+the\\s+game,");
    /** The condition {@link #FOLLOWUP_IF_TOTAL_POWER_PLAY_ONTO_FIELD} opens with, inside a whole "choose …" text. */
    static final Pattern CHOSEN_TOTAL_POWER_IS = Pattern.compile(
        "(?i)\\bif\\s+the\\s+total\\s+of\\s+their\\s+power\\s+is\\s+(?<total>\\d+),");
    /**
     * {@link #FOLLOWUP_PLAY_ONTO_FIELD} as the whole followup, with nothing qualifying it — the one
     * followup a "with different names" choose is read behind (15-140S Rufus).
     */
    static final Pattern FOLLOWUP_PLAY_ONTO_FIELD_ALONE = Pattern.compile(
        "(?i)^Play\\s+(?:it|them)\\s+onto\\s+the\\s+field[.!]?\\s*$"
    );

    /**
     * Matches "Play it/them onto <b>your</b> field" — 19-127L Relm and 22-048H Nanaa Mihgo, both
     * of which take the card out of the <em>opponent's</em> Break Zone, so the side it lands on is
     * the whole point of the wording.
     *
     * <p>Checked ahead of {@link #FOLLOWUP_PLAY_ONTO_FIELD}. The two cannot actually overlap —
     * that one needs "onto [the] field" with nothing between — which is exactly why this wording
     * matched nothing at all and both cards reported an unread followup.
     *
     * <p>Anchored end to end, and read with {@code matches()} rather than {@code find()}. Other
     * printings put a condition in front of the same phrase — 7-087R Exdeath's "if its cost is
     * equal to or less than the number of Backups you control", 11-129H Chaos's "you may pay
     * 《X》 … if its cost is X" — and a find() claimed the play out of the middle of those
     * sentences and ran it ungated, which is strictly stronger than printed. Those keep their
     * unread marker until someone reads the condition too.
     */
    static final Pattern FOLLOWUP_PLAY_ONTO_OWN_FIELD = Pattern.compile(
        "(?i)^Play\\s+(?:it|them)\\s+onto\\s+your\\s+field[.!]?\\s*$"
    );

    // =========================================================================================
    // Play onto the field; add to hand
    // =========================================================================================
    /** Matches "Play it onto the field dull" or "Play them onto the field dull". */
    static final Pattern FOLLOWUP_PLAY_ONTO_FIELD_DULL = Pattern.compile(
        "(?i)Play\\s+(?:it|them)\\s+onto\\s+(?:the\\s+)?field\\s+dull[.!]?"
    );
    /**
     * "Play the [Forward|Character|…] placed in the Break Zone onto the field dull" — Lunafreya
     * 8-132L's payoff, naming the card whose arrival in the Break Zone fired the very trigger this
     * effect hangs off.
     *
     * <p>No name and no choice: the definite article points back at the trigger's own event, which
     * is why the effect takes no target and reads {@code MainWindow.triggeringBrokenCard} instead.
     */
    /**
     * "Search for a [Type] with the same name and add it to your hand" -- Mira 4-137L's payoff,
     * where the name is the one the trigger just supplied: the Monster whose arrival in the Break
     * Zone fired the ability.
     *
     * <p>The third member of the trigger-card family beside
     * {@link #PLAY_BROKEN_CARD_ONTO_FIELD_DULL} and {@link #ADD_TRIGGERING_BROKEN_CARD_TO_HAND},
     * and read the same way: nothing is named and nothing is chosen, so the effect takes no target
     * and resolves against the trigger now running.
     *
     * <p>Deliberately refuses the "as the [Type] you put into the Break Zone" tail. Magic Pot
     * 4-094R spells the source out that way because there the Break Zone card is part of an
     * <em>action ability's cost</em>, not a trigger's event -- no trigger is resolving when it
     * runs, so this effect would find no card and quietly fetch nothing.
     *
     * <p>Takes the indefinite article only, never a numeral, and that is what separates it from
     * the chosen-card family: Mira alone prints "search for <b>a</b> Monster with the same name",
     * while 12-106R Relm, 23-078C Alisaie and 27-052H Chaos all print "search for <b>1</b>
     * Character with the same name" and mean the card the player has just chosen. Nothing in
     * either sentence says which card "the same name" points at -- only the context does, and
     * {@code parse()} has none -- so the article is the whole of the available signal. It
     * separates the corpus cleanly; a printing that broke the correspondence would need the
     * distinction made where the context is instead.
     *
     * <p>Anchored end to end and matched with {@code matches()}, for the reason
     * {@link #ADD_TRIGGERING_BROKEN_CARD_TO_HAND} is: under {@code find()} it would claim the tail
     * of those abilities whatever the article said.
     *
     * <p>Groups: {@code type} (the card type searched for), {@code destination}.
     */
    static final Pattern SEARCH_MATCHING_TRIGGERING_BROKEN_CARD = Pattern.compile(
        "(?i)^search\\s+for\\s+an?\\s+" +
        "(?<type>Forward|Backup|Monster|Character|Summon|card)s?\\s+" +
        "with\\s+the\\s+same\\s+name\\s+and\\s+" +
        "(?<destination>add\\s+it\\s+to\\s+your\\s+hand" +
        "|play\\s+it\\s+onto\\s+(?:the\\s+)?field)[.!]?$"
    );
    /**
     * "Search for 1 Category [C] Character of the same card type and add it to your hand." —
     * Mira 11-122H, hanging off her "when a Category FFCC Character other than Mira you control is
     * put from the field into the Break Zone" trigger.
     *
     * <p>The type sibling of {@link #SEARCH_MATCHING_TRIGGERING_BROKEN_CARD}: there the event
     * supplies a name and the sentence keeps its own type, here the event supplies the type and the
     * sentence keeps its own Category. Neither names the card it copies from, which is what puts
     * both in the trigger-card family rather than in the ordinary search chain.
     *
     * <p>Anchored end to end and matched with {@code matches()}, for the reason its sibling is: the
     * tail of an ordinary "search for … and add it to your hand" would otherwise be claimed under
     * {@code find()}, and that sentence's type filter is printed rather than inherited.
     *
     * <p>Group {@code category} is the Category the search is confined to.
     */
    static final Pattern SEARCH_SAME_CARD_TYPE_AS_TRIGGERING_BROKEN_CARD = Pattern.compile(
        "(?i)^search\\s+for\\s+1\\s+Category\\s+(?<category>.+?)\\s+Characters?\\s+" +
        "of\\s+the\\s+same\\s+card\\s+type\\s+and\\s+add\\s+it\\s+to\\s+your\\s+hand[.!]?$"
    );
    /**
     * "Search for 1 [Type] of the same cost as the total cost of discarded cards to cast [Self] and
     * add it to your hand." — 16-107R Ezel, the only printing.
     *
     * <p>The cost is the sum of what was discarded from hand for CP while paying for this very
     * card, which is knowable only at resolution — so the pattern captures nothing of it but the
     * card's own name, and {@code ActionResolverSearch} reads the total off the context.
     *
     * <p>{@code name} is checked against the source by the parser, the guard every self-naming
     * clause in this file carries: the payment record is per-card, and a sentence naming some other
     * printing would be asking about a cast this one did not make.
     *
     * <p>Anchored end to end, so the ordinary search chain keeps every sentence whose cost filter
     * is printed rather than counted.
     */
    static final Pattern SEARCH_COST_OF_CARDS_DISCARDED_TO_CAST = Pattern.compile(
        "(?i)^search\\s+for\\s+1\\s+(?<type>Forward|Backup|Monster|Character|Summon|card)s?\\s+" +
        "of\\s+the\\s+same\\s+cost\\s+as\\s+the\\s+total\\s+cost\\s+of\\s+discarded\\s+cards?\\s+" +
        "to\\s+cast\\s+(?<name>.+?)\\s+and\\s+add\\s+it\\s+to\\s+your\\s+hand[.!]?$"
    );
    static final Pattern PLAY_BROKEN_CARD_ONTO_FIELD_DULL = Pattern.compile(
        "(?i)^Play\\s+the\\s+(?:Forward|Backup|Monster|Character|card)\\s+placed\\s+in\\s+the\\s+" +
        "Break\\s+Zone\\s+onto\\s+(?:the\\s+)?field\\s+dull[.!]?$"
    );
    /**
     * "Play it onto the field[ dull]." as the payoff of a watcher of <em>another</em> card going to
     * the Break Zone — Bartz 15-055H, where "it" is the Job Warrior of Light that went. Anchored;
     * only {@code ActionResolverPlay#tryParsePlayWatchedBrokenCardOntoField} reads it, and only for
     * a source that prints such a watcher. Group {@code dull}.
     */
    static final Pattern PLAY_IT_ONTO_FIELD = Pattern.compile(
        "(?i)^Play\\s+it\\s+onto\\s+(?:the|your)\\s+field(?<dull>\\s+dull)?[.!]?$"
    );
    /**
     * "Play 1 face down Card Name &lt;name&gt; from your LB deck onto the field dull. If you do so,
     * turn 1 face down card in your LB deck face up." — 23-118H Ardyn, the corpus's only ability
     * that reaches into its own LB deck. Groups {@code name} and {@code turnup}.
     *
     * <p>Anchored end to end and read whole, because the two sentences are one effect: the turn-up
     * is what the play costs, and a pattern that stopped at the full stop would leave a second
     * sentence for a find()-based parser to claim on its own terms. {@code turnup} is optional and
     * captured rather than assumed, so a printing that plays without the price — none today —
     * resolves as what it says instead of paying one it never named.
     *
     * <p>"Face down" is the LB deck's own word for unspent. The ability reaches a zone nothing else
     * in the resolver touches, so both halves go through purpose-built primitives:
     * {@link GameContext#playFaceDownLbCardOntoFieldDull} and
     * {@link GameContext#turnOneFaceDownLbCardFaceUp}.
     */
    static final Pattern PLAY_FACE_DOWN_LB_CARD_ONTO_FIELD_DULL = Pattern.compile(
        "(?is)^Play\\s+1\\s+face\\s+down\\s+Card\\s+Name\\s+(?<name>.+?)\\s+from\\s+your\\s+" +
        "LB\\s+deck\\s+onto\\s+(?:the\\s+)?field\\s+dull[.!]" +
        "(?<turnup>\\s+If\\s+you\\s+do\\s+so,\\s+turn\\s+1\\s+face\\s+down\\s+card\\s+in\\s+your\\s+" +
        "LB\\s+deck\\s+face\\s+up[.!]?)?\\s*$"
    );
    /**
     * "Add it to your hand." standing alone as a whole effect — Gogo 24-022H, whose "it" is the
     * Category VI Forward whose arrival in the Break Zone fired the trigger this effect hangs off.
     *
     * <p>The salvage twin of {@link #PLAY_BROKEN_CARD_ONTO_FIELD_DULL} and read the same way: the
     * pronoun points at the trigger's own event, so the effect takes no target.
     *
     * <p>Anchored end to end and matched with {@code matches()}, because the sentence is three
     * common words. Under {@code find()} it would claim the tail of every "choose … . Add it to
     * your hand." ability and resolve it with the selection dropped — which is how an earlier
     * attempt at this card broke 10-127H Citra and 14-073R Muraga Fennes. Anchoring is not enough
     * on its own: the guard is that both of those now parse as a whole through the choose chain,
     * which runs first, so this never sees their trailing sentence.
     */
    static final Pattern ADD_TRIGGERING_BROKEN_CARD_TO_HAND = Pattern.compile(
        "(?i)^Add\\s+it\\s+to\\s+your\\s+hand[.!]?$"
    );
    /**
     * Matches "When it enters the field, if it is [cond], [inner]" — a conditional secondary
     * for Play-onto-field that fires only when the played card satisfies the condition.
     * Group {@code cond} is fed to {@link #parseRevealCondition}; group {@code inner}
     * is parsed as a standalone effect via {@link #parse}.
     */
    static final Pattern FOLLOWUP_PLAY_ONTO_FIELD_WHEN_ENTERS_CONDITIONAL = Pattern.compile(
        "(?i)^When\\s+it\\s+enters\\s+(?:the\\s+)?field,?\\s+if\\s+it\\s+is\\s+(?<cond>.+?),\\s*(?<inner>.+?)[.!]?$",
        Pattern.DOTALL
    );
    /**
     * Matches "If its cost is equal to or less than the number of Job [job] you control, play it onto the field."
     * Group {@code job} captures the job name (without "Job " prefix).
     */
    static final Pattern FOLLOWUP_PLAY_IF_COST_LE_JOB_COUNT = Pattern.compile(
        "(?i)If\\s+its\\s+cost\\s+is\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+number\\s+of\\s+" +
        "Job\\s+(?<job>.+?)\\s+you\\s+control[,.]\\s+play\\s+it\\s+onto\\s+(?:the\\s+)?field[.!]?"
    );
    /**
     * The card-type sibling of {@link #FOLLOWUP_PLAY_IF_COST_LE_JOB_COUNT}: "If its cost is equal
     * to or less than the number of [Element] [Category X] &lt;Type&gt; you control, play it onto
     * [the|your] field." — 24-053H Minwu and 7-087R Exdeath, who both count Backups.
     *
     * <p>Read <b>after</b> the Job pattern above, and that order is load-bearing. A "Job X Forwards
     * you control" phrase (5-163S Urianger) satisfies both readings, and the Job one is the more
     * specific: letting this claim it would drop the Job and count every Forward on the board.
     *
     * <p>Carries no Job group of its own for the same reason, and that absence is also what keeps
     * 12-124L Thancred out. His "the number of Water Forwards and/or Water Backups you control"
     * is a union this cannot express; with only fixed alternatives here and no lazy group to
     * backtrack into, the phrase fails at " and/or" and he stays unread rather than being counted
     * as Forwards alone.
     *
     * <p>Group {@code own} is the field played onto: "your" on Exdeath, who chooses from
     * <em>either</em> player's Break Zone and so needs the card to arrive on his own side, against
     * "the" on Minwu, who only ever reaches his own Break Zone and for whom the two coincide.
     *
     * <p>Groups: {@code element}, {@code category} — optional filters; {@code type} — required;
     * {@code own} — "your", "the", or absent.
     */
    static final Pattern FOLLOWUP_PLAY_IF_COST_LE_FIELD_COUNT = Pattern.compile(
        "(?i)^If\\s+its\\s+cost\\s+is\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+number\\s+of\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?<type>Forwards?|Backups?|Monsters?|Characters?)" +
        "\\s+you\\s+control[,.]\\s+play\\s+it\\s+onto\\s+(?<own>your|the)?\\s*field[.!]?$"
    );
    /**
     * The plural spelling of {@link #FOLLOWUP_PLAY_IF_COST_LE_FIELD_COUNT}: "Play all the
     * [Type]s among them of cost equal to or less than the number of [Element] [Category X]
     * &lt;Type&gt; you control onto [the|your] field." — B-026 Exdeath, the reprint of 7-087R
     * that chooses up to three instead of one.
     *
     * <p>Same condition, same payoff, same groups, said as one sentence instead of two: the
     * singular form states the cost gate and then plays "it", while this one names the set and
     * folds the gate in as a qualifier on it. The branch that reads them is shared, and already
     * looped over the selection before this existed — the two older cards simply never chose
     * more than one.
     *
     * <p>Group names are deliberately those of its sibling so one branch can read either matcher.
     * {@code own} carries the same meaning and matters for the same reason: Exdeath reaches into
     * both Break Zones, so a card taken from across the table has to arrive on his own side.
     */
    static final Pattern FOLLOWUP_PLAY_ALL_AMONG_THEM_COST_LE_FIELD_COUNT = Pattern.compile(
        "(?i)^Play\\s+all\\s+the\\s+(?:Forwards?|Backups?|Monsters?|Characters?)\\s+among\\s+them\\s+" +
        "of\\s+cost\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+number\\s+of\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?<type>Forwards?|Backups?|Monsters?|Characters?)" +
        "\\s+you\\s+control\\s+onto\\s+(?<own>your|the)?\\s*field[.!]?$"
    );
    /**
     * The general form of the cost gate: "If its cost is equal to or less than the number of
     * &lt;count phrase&gt;, &lt;payoff&gt;." — where the payoff is anything the shared target-action
     * vocabulary can apply to the card the choose already picked.
     *
     * <p>Eleven abilities across nine cards print this and <em>every one of them was resolving
     * ungated</em>: the payoff arms in the choose chain scan with {@code find()}, so each took its
     * verb out of the middle of the sentence and ran it with the cost condition dropped. 21-090R
     * Cloud, 22-078C Sice, 25-078H Seven, 28-095L Lumina, 29-077C Aranea and 12-124L Thancred all
     * broke a Forward of any cost; 11-107C Izayoi bounced one; 21-102L Gau and 19-118L Yuna decked
     * one. This is read ahead of all of them, which is the whole point of it.
     *
     * <p>The count phrase admits one optional Element, one optional Category, an optional Job and
     * an optional type, plus two unions. 12-124L Thancred prints an "and/or" of two types ("Water
     * Forwards and/or Water Backups"); 11-107C Izayoi a Job or a card name ("Job Ninja or Card Name
     * Ninja"), whose name half is group {@code jobname}. It sits inside the Job group so the lazy
     * Job stops at "Ninja" rather than swallowing the whole union as one Job that matches nobody.
     * A union of <em>different</em> Elements is refused rather than guessed: the
     * second element is captured so the parser can compare the two and decline when they differ,
     * because a single {@code countSelfFieldCards} call carries one element filter and answering
     * with either half would be a wrong number rather than a missing one.
     *
     * <p>Group {@code damage} is the other budget the family prints: "equal to or less than the
     * damage you have received" (12-084C Vivi, 5-086L Cecil, 16-081R Mira).
     *
     * <p>The payoff is left open and validated by handing it to {@code parseTargetAction}, the same
     * way {@link #SECONDARY_CONDITION_GATED_ACTION_ALSO} does — the vocabulary of what a followup
     * can do to an already-chosen card lives there, and listing it twice would date. A payoff that
     * vocabulary cannot read makes the whole gate decline, so the text falls through unread rather
     * than running the half of it that was understood.
     *
     * <p>Groups: {@code element}/{@code category}/{@code job}/{@code type}, the Job union's
     * {@code jobname} and the type union's {@code element2}/{@code type2}; {@code payoff} — the
     * verb phrase.
     */
    static final Pattern FOLLOWUP_COST_LE_FIELD_COUNT_ACTION = Pattern.compile(
        // Every optional group owns its own *leading* whitespace rather than a trailing one. With
        // the space on the trailing side, an absent type left two separators to match where the
        // text has one, so the commonest phrase in the family — a Job with no card type after it,
        // "the number of Job Class Zero Cadet you control" — silently failed while the same phrase
        // with a type ("Job Scion of the Seventh Dawn Forwards") matched. It also lets "\\s+" absorb
        // the stray double space 21-090R Cloud prints after its Category.
        "(?i)^If\\s+its\\s+cost\\s+is\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+" +
        "(?:(?<damage>damage\\s+you\\s+have\\s+received)|number\\s+of" +
        "(?:\\s+(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))?" +
        "(?:\\s+Category\\s+(?<category>\\S+))?" +
        "(?:\\s+Job\\s+(?<job>.+?)(?:\\s+or\\s+Card\\s+Name\\s+(?<jobname>.+?))?)?" +
        "(?:\\s+(?<type>Forwards?|Backups?|Monsters?|Characters?))?" +
        "(?:\\s+and/or" +
            "(?:\\s+(?<element2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))?" +
            "\\s+(?<type2>Forwards?|Backups?|Monsters?|Characters?)" +
        ")?" +
        "\\s+you\\s+control),\\s+(?<payoff>.+?)[.!]?$"
    );
    /**
     * Matches "If its cost is X, play it onto the field." — Leo 13-067L, where X is the number of
     * Kingdom Counters the activation removed. An exact match on the cost, not a ceiling, which is
     * what separates it from {@link #FOLLOWUP_PLAY_IF_COST_LE_JOB_COUNT} beside it.
     */
    static final Pattern FOLLOWUP_PLAY_IF_COST_IS_X = Pattern.compile(
        "(?i)If\\s+its\\s+cost\\s+is\\s+X[,.]\\s+play\\s+it\\s+onto\\s+(?:the\\s+)?field[.!]?"
    );
    /**
     * Matches "You may pay 《X》. [When you do so,] if its cost is X, play it onto the|your
     * field." — 17-115R Maquis the Phantasm and 11-129H Chaos, read off the <em>whole</em> choose
     * followup rather than either sentence alone.
     *
     * <p>Split at the ". ", the first half is an offer to pay for nothing and the second is
     * {@link #FOLLOWUP_PLAY_IF_COST_IS_X} with no X to compare against: that pattern's own card
     * (13-067L Leo) gets its X from a variable counter cost paid before the ability resolves,
     * while here the player names X at resolution by choosing what to pay. So the two sentences
     * are one effect and have to be matched together.
     *
     * <p>The "When you do so," bridge is optional because the two printings differ only by it,
     * and "If you do so," is accepted beside it: the corpus uses the two interchangeably for one
     * rule — Materia 13-103L and Snow 5-041R print the same effect each way.
     *
     * <p>Group {@code own} is set by the "your field" spelling, which lands the card on the
     * ability user's side rather than on the side the Break Zone belonged to. Both printings take
     * from their own Break Zone, so the two agree today; the group is read anyway, because a
     * wording that says whose field it means should not be answered by a guess.
     */
    static final Pattern FOLLOWUP_MAY_PAY_X_PLAY_IF_COST_IS_X = Pattern.compile(
        "(?i)^You\\s+may\\s+pay\\s+《X》[.!]?\\s+" +
        "(?:(?:(?<when>When)|If)\\s+you\\s+do\\s+so,\\s+)?" +
        "if\\s+its\\s+cost\\s+is\\s+X[,.]\\s+play\\s+it\\s+onto\\s+" +
        "(?:(?<own>your)\\s+|the\\s+)?field[.!]?$"
    );
    /**
     * Matches "If its cost is equal to or less than the number of cards in your hand, return it to its owner's hand."
     * Used by Leviathan (5-139C) EX Burst.
     */
    static final Pattern FOLLOWUP_RETURN_IF_COST_LE_HAND = Pattern.compile(
        "(?i)If\\s+its\\s+cost\\s+is\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+number\\s+of\\s+" +
        "cards?\\s+in\\s+your\\s+hand,?\\s+return\\s+it\\s+to\\s+its\\s+owner'?s?\\s+hand[.!]?"
    );
    /** Matches "Add it to your hand" or "Add them to your hand". */
    static final Pattern FOLLOWUP_ADD_TO_HAND = Pattern.compile(
        "(?i)Add\\s+(?:it|them)\\s+to\\s+your\\s+hand"
    );
    /**
     * A second effect inside the add's own sentence, read from just after
     * {@link #FOLLOWUP_ADD_TO_HAND}: ", then discard 1 card" (27-067C Pictomancer (XIV)) or
     * " and draw 1 card" (23-113R Leviathan). Group {@code eff}.
     */
    static final Pattern FOLLOWUP_ADD_TO_HAND_THEN = Pattern.compile(
        "(?i)^(?:,\\s*then|,?\\s+and(?:\\s+then)?)\\s+(?<eff>.+?)[.!]?$",
        Pattern.DOTALL
    );
    /**
     * Matches a conditional secondary clause that depends on the card just added to hand:
     * "If (it|the added card) (is|has) [cond], [inner effect]".
     * Group {@code cond} is fed to {@link #parseRevealCondition}; group {@code inner}
     * is parsed as a standalone effect via {@link #parse}.
     */
    static final Pattern FOLLOWUP_ADD_TO_HAND_CONDITIONAL_SECONDARY = Pattern.compile(
        "(?i)^If\\s+(?:it|the\\s+added\\s+card)\\s+(?:is|has)\\s+(?<cond>[^,]+?)" +
        ",\\s*(?<inner>.+?)[.!]?$",
        Pattern.DOTALL
    );
    /**
     * The {@code inner} of a {@link #FOLLOWUP_ADD_TO_HAND_CONDITIONAL_SECONDARY} when it replaces
     * the add to hand rather than adding to it — "play it onto the field <b>instead</b>"
     * (24-085C Mid). Group {@code action} is the bare action, for {@link #parseTargetAction}.
     *
     * <p>Only the replacing form is read here. An inner effect that acts on the chosen card has to
     * be applied to that target, and without "instead" the printed text would be asking for the
     * card to be both added to hand and acted on in the Break Zone it has left — so an unrecognised
     * wording is left to the standalone parse rather than guessed at.
     */
    static final Pattern FOLLOWUP_ADD_TO_HAND_INNER_INSTEAD = Pattern.compile(
        "(?i)^(?<action>.+?)\\s+instead[.!]?$",
        Pattern.DOTALL
    );

    // =========================================================================================
    // Block and cannot-be-blocked restrictions
    // =========================================================================================
    /**
     * Matches "it cannot block this turn" or
     * "It gains 'This Forward cannot block.' until the end of the turn."
     */
    static final Pattern FOLLOWUP_CANNOT_BLOCK = Pattern.compile(
        "(?i)(?:" +
            "(?:it|they)\\s+cannot\\s+block\\s+this\\s+turn" +
        "|" +
            "(?:it|they)\\s+gains?\\s+['\"]This\\s+Forward\\s+cannot\\s+block\\.['\"]" +
            "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn" +
        ")[.!]?"
    );
    /**
     * Matches "It cannot be blocked [by a Forward of cost N or more/less] this turn."
     * Groups: {@code costval} (optional), {@code costcmp} (optional: "more" or "less")
     */
    static final Pattern FOLLOWUP_CANNOT_BE_BLOCKED = Pattern.compile(
        "(?i)it\\s+cannot\\s+be\\s+blocked" +
        "(?:\\s+by\\s+a\\s+Forward\\s+of\\s+cost\\s+(?<costval>\\d+)(?:\\s+or\\s+(?<costcmp>less|more))?)?" +
        "\\s+this\\s+turn\\.?"
    );
    /**
     * Matches a target-side grant of a quoted "cannot be blocked" ability:
     * "it gains \"This Forward cannot be blocked[ by a Forward of cost N or more/less].\" until the
     * end of the turn." -- 24-043C Thief.
     *
     * <p>Distinct from {@link #FOLLOWUP_CANNOT_BE_BLOCKED}, which reads the same restriction stated
     * directly ("It cannot be blocked this turn."). This one is the granted phrasing, and Thief
     * prints it behind an "If you control N or more ..." gate, which is why it is read through
     * {@code parseTargetAction} rather than as a choose followup of its own.
     * <ul>
     *   <li>Group {@code cost} -- the cost threshold; absent for the unrestricted form</li>
     *   <li>Group {@code cmp}  -- "more" or "less"; absent with {@code cost}</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_GAINS_QUOTED_CANNOT_BE_BLOCKED = Pattern.compile(
        "(?i)^(?:it|they)\\s+gains?\\s+(?<q>[\"'])This\\s+Forward\\s+cannot\\s+be\\s+blocked" +
        "(?:\\s+by\\s+a\\s+Forward\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+(?<cmp>more|less))?" +
        "[.!]?\\k<q>\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$"
    );
    /**
     * Matches "It can only be blocked by a Forward of cost equal or inferior to its own this turn."
     */
    static final Pattern FOLLOWUP_ONLY_BLOCKED_BY_COST_LE_OWN = Pattern.compile(
        "(?i)it\\s+can\\s+only\\s+be\\s+blocked\\s+by\\s+a\\s+Forward\\s+of\\s+cost\\s+" +
        "(?:equal\\s+or\\s+inferior\\s+to|inferior\\s+or\\s+equal\\s+to|equal\\s+to\\s+or\\s+less\\s+than)\\s+" +
        "its\\s+own\\s+this\\s+turn[.!]?"
    );
    /** Matches "All Forwards cannot block this turn." — global block-prevention. */
    static final Pattern STANDALONE_ALL_FORWARDS_CANNOT_BLOCK = Pattern.compile(
        "(?i)All\\s+Forwards?\\s+cannot\\s+block\\s+this\\s+turn[.!]?"
    );
    /** Matches "All Forwards of cost N or less/more cannot block this turn." */
    static final Pattern STANDALONE_FORWARDS_OF_COST_CANNOT_BLOCK = Pattern.compile(
        "(?i)All\\s+Forwards?\\s+of\\s+cost\\s+(?<costval>\\d+)\\s+or\\s+(?<cmp>less|more)\\s+cannot\\s+block\\s+this\\s+turn[.!]?"
    );
    /**
     * Matches "At the end of your next turn, if [Name] is on the field, your opponent loses the game."
     */
    static final Pattern END_OF_NEXT_TURN_IF_CARD_ON_FIELD_OPP_LOSES = Pattern.compile(
        "(?i)At\\s+the\\s+end\\s+of\\s+your\\s+next\\s+turn,?\\s+if\\s+(?<name>.+?)\\s+is\\s+on\\s+the\\s+field,?\\s+" +
        "your\\s+opponent\\s+loses\\s+the\\s+game[.!]?"
    );
    /**
     * Matches the bare "Your opponent loses the game." — not a whole ability anywhere in the
     * corpus, but the payoff PR-150 The Scions of the Seventh Dawn reaches through the control
     * gate that counts its Job.
     *
     * <p>Anchored at both ends, which is what keeps it off the only other printing of the clause:
     * Sin 7-130L and B-011 carry it inside "At the end of your next turn, if Sin is on the field,
     * your opponent loses the game.", where the loss is both scheduled and conditional. A reader
     * that took it out of the middle of that sentence would end the game on resolution instead —
     * the failure mode this file's header warns about, and an unusually expensive one here, since
     * the effect it would skip past is the whole game.
     */
    static final Pattern OPPONENT_LOSES_THE_GAME = Pattern.compile(
        "(?i)^Your\\s+opponent\\s+loses\\s+the\\s+game[.!]?$"
    );
    /**
     * Matches "All the Forwards opponent controls lose all abilities until the end of the turn."
     *
     * <p>The possessive is optional on either side of "all": printings say "lose all abilities"
     * (16-106R Andrea Rhodea), "lose all their abilities" (24-105R Malboro) and plain "lose their
     * abilities" (7-119H Halicarnassus) for one and the same effect. Its parser anchors with
     * matches(), so Malboro's longer "... and 3000 power" is not claimed off this prefix — that
     * text is a different effect and has its own pattern,
     * {@link #OPP_FWDS_LOSE_ALL_ABILITIES_AND_POWER_EOT}, read ahead of this one.
     *
     * <p>Group {@code job}: a Job filter, which only arrives by substitution — 27-010L Xande's
     * "the Forwards with the named Job" reaches here as "the Job &lt;X&gt; Forwards".
     */
    static final Pattern OPP_FWDS_LOSE_ALL_ABILITIES_EOT = Pattern.compile(
        "(?i)All\\s+(?:the\\s+)?(?:Job\\s+(?<job>.+?)\\s+)?Forwards?\\s+(?:(?:your\\s+)?opponent\\s+controls?)\\s+" +
        "lose\\s+(?:all\\s+)?(?:their\\s+)?abilities\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "All [the] Characters [other than &lt;Elements&gt;] opponent controls lose all their
     * abilities until the end of the turn." — 2-138L Yuna, whose sweep spares Light and Dark, and
     * 22-027R Shiva, who prints it with nothing spared.
     *
     * <p>The Character sibling of {@link #OPP_FWDS_LOSE_ALL_ABILITIES_EOT} rather than a widening
     * of it, because the two sweep different boards: that one silences Forwards, this one every
     * zone the opponent has. Keeping them apart also keeps the noun honest — a text saying
     * "Forwards" must not reach a parser that silences Backups too.
     *
     * <p>Only the printed word order is admitted: the exclusion sits between the noun and the
     * control clause, which is where both printings put it. The choose grammar accepts the mirror
     * order as well, but it has printings that need it and this family has none, and a slot with
     * no card behind it is a slot nothing is checking.
     *
     * <p>"Lightning" precedes "Light" in the Element alternation, as everywhere else in this file:
     * the other order matches the first five letters of "Lightning" and reads it as Light.
     *
     * <p>Group {@code excludeelems} — the spared Elements, joined by "and" or "or"; absent when
     * the sentence spares none.
     */
    static final Pattern OPP_CHARACTERS_LOSE_ALL_ABILITIES_EOT = Pattern.compile(
        "(?i)^All\\s+(?:the\\s+)?Characters?" +
        "(?:\\s+other\\s+than\\s+(?<excludeelems>" +
        "(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
        "(?:\\s+(?:and|or)\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*))?" +
        "\\s+(?:your\\s+)?opponent\\s+controls?\\s+" +
        "lose\\s+(?:all\\s+)?(?:their\\s+)?abilities\\s+" +
        "until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$"
    );
    /**
     * Matches "[Until the end of the turn,] all the Forwards opponent controls lose all their
     * abilities and N power[ until the end of the turn]." — 24-105R Malboro.
     *
     * <p>Two effects in one sentence, which is why it cannot be composed from the two parsers that
     * already exist for its halves: {@link #OPP_FWDS_LOSE_ALL_ABILITIES_EOT} anchors with
     * {@code matches()} and so refuses the longer text (deliberately — see its note), and the mass
     * power sweep needs "lose N power" with nothing between the verb and the number.
     *
     * <p>The duration may be printed at either end; Malboro states it first. Group {@code amount}
     * is the power lost.
     */
    static final Pattern OPP_FWDS_LOSE_ALL_ABILITIES_AND_POWER_EOT = Pattern.compile(
        "(?i)^\\s*(?:Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+)?" +
        "all\\s+(?:the\\s+)?Forwards?\\s+(?:your\\s+)?opponent\\s+controls?\\s+" +
        "lose\\s+(?:all\\s+)?(?:their\\s+)?abilities\\s+and\\s+(?<amount>\\d+)\\s+power" +
        "(?:\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn)?[.!]?\\s*$"
    );
    /**
     * Matches "All the Forwards opponent controls lose N power for each CP required to play them
     * until the end of the turn." (Flare Star / Ozma).
     * Group {@code amount} — power lost per CP of cost.
     */
    static final Pattern OPP_FWDS_LOSE_POWER_PER_PLAY_COST = Pattern.compile(
        "(?i)All\\s+(?:the\\s+)?Forwards?\\s+(?:(?:your\\s+)?opponent\\s+controls?)\\s+" +
        "lose\\s+(?<amount>\\d+)\\s+power\\s+for\\s+each\\s+CP\\s+required\\s+to\\s+play\\s+them\\s+" +
        "until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "All the Forwards opponent controls cannot block Forwards with a power inferior to their own this turn."
     */
    static final Pattern OPP_FWDS_CANNOT_BLOCK_INFERIOR_POWER_THIS_TURN = Pattern.compile(
        "(?i)All\\s+(?:the\\s+)?Forwards?\\s+(?:(?:your\\s+)?opponent\\s+controls?)\\s+" +
        "cannot\\s+block\\s+Forwards?\\s+with\\s+a\\s+power\\s+inferior\\s+to\\s+their\\s+own\\s+this\\s+turn[.!]?"
    );
    /**
     * Matches "Each Forward can only be blocked by a Forward with a cost inferior or equal to
     * its own this turn." — global rule applying to all attackers on both sides.
     */
    static final Pattern ALL_FWDS_BLOCKED_ONLY_BY_LOWER_COST_THIS_TURN = Pattern.compile(
        "(?i)Each\\s+Forward\\s+can\\s+only\\s+be\\s+blocked\\s+by\\s+a\\s+Forward\\s+with\\s+a\\s+cost\\s+" +
        "inferior\\s+or\\s+equal\\s+to\\s+its\\s+own\\s+this\\s+turn[.!]?"
    );
    /**
     * Matches "During this turn, the power of Forwards opponent controls cannot be increased by Summons or abilities."
     * Action-ability counterpart to the persistent field effect FA_OPP_FORWARD_POWER_BOOST_SUPPRESSED.
     */
    static final Pattern OPP_FWD_POWER_BOOST_SUPPRESSED_THIS_TURN = Pattern.compile(
        "(?i)During\\s+this\\s+turn,?\\s+the\\s+power\\s+of\\s+Forwards?\\s+(?:your\\s+)?opponent\\s+controls?\\s+" +
        "cannot\\s+be\\s+increased\\s+by\\s+Summons?\\s+or\\s+abilit(?:y|ies)[.!]?"
    );
    /** Matches "[CardName] cannot be blocked this turn." — self-referential standalone form. */
    static final Pattern STANDALONE_SELF_CANNOT_BE_BLOCKED = Pattern.compile(
        "(?i)(?<subject>.+?)\\s+cannot\\s+be\\s+blocked" +
        "(?:\\s+by\\s+a\\s+Forward\\s+of\\s+cost\\s+(?<costval>\\d+)(?:\\s+or\\s+(?<costcmp>less|more))?)?" +
        "\\s+this\\s+turn[.!]?"
    );
    /** Matches "if possible, it must block this turn" or the gains-until-EOT equivalent. */
    static final Pattern FOLLOWUP_MUST_BLOCK = Pattern.compile(
        "(?i)(?:" +
            "if\\s+possible[,]?\\s+it\\s+must\\s+block\\s+this\\s+turn" +
            "|it\\s+gains\\s+[\"']If\\s+possible[,]?\\s+this\\s+Forward\\s+must\\s+block\\.?[\"']\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn" +
        ")[.!]?"
    );
    /** "it gains … and "This Forward must block if possible."" (21-072H Tulien), naming no attacker. */
    static final Pattern GIVES_MUST_BLOCK = Pattern.compile("(?i)\"This\\s+Forward\\s+must\\s+block\\s+if\\s+possible\\.?\"");
    /**
     * Matches the attacker-specific must-block grant: "It gains &quot;This Forward must block
     * [CardName] if possible.&quot; until the end of the turn." (Dio 26-075C).
     *
     * <p>Distinct from {@link #FOLLOWUP_MUST_BLOCK}, whose quoted text is the unqualified
     * "If possible, this Forward must block." — that one names no attacker and compels the
     * chosen Forward to block whoever attacks. Here the compulsion only bites when
     * {@code cardname} is the attacker, so the two cannot share a handler.
     *
     * <p>Group {@code cardname} — the attacker the chosen Forward is compelled to block.
     */
    static final Pattern FOLLOWUP_GAINS_MUST_BLOCK_NAMED_UNTIL_EOT = Pattern.compile(
        "(?i)it\\s+gains\\s+[\"']This\\s+Forward\\s+must\\s+block\\s+(?<cardname>.+?)\\s+if\\s+possible[.!]?[\"']" +
        "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?"
    );
    /**
     * The same compulsion stated inline rather than as a quoted grant: "If it is possible, it must
     * block [CardName] this turn" (Lightning 1-141L's Army of One) and "it must block [CardName]
     * this turn if possible" (Galuf 7-067L). Group {@code cardname} — the attacker to block.
     *
     * <p>Kept apart from {@link #FOLLOWUP_MUST_BLOCK}, which reads the unqualified compulsion.
     * The two cannot overlap — that one requires "block" and "this turn" to be adjacent, and the
     * attacker's name sits between them here — but they must not share a handler either, since
     * the unqualified form compels the Forward against every attacker.
     */
    static final Pattern FOLLOWUP_MUST_BLOCK_NAMED_INLINE = Pattern.compile(
        "(?i)(?:If\\s+it\\s+is\\s+possible,\\s+)?it\\s+must\\s+block\\s+(?<cardname>.+?)\\s+" +
        "this\\s+turn(?:\\s+if\\s+possible)?[.!]?"
    );

    // =========================================================================================
    // Return to hand
    // =========================================================================================
    /** Matches "Return it to its owner's hand and draw N card(s)." — group {@code draw} is the count. */
    static final Pattern FOLLOWUP_RETURN_AND_DRAW = Pattern.compile(
        "(?i)Return\\s+it\\s+to\\s+its\\s+owner's\\s+hand\\s+and\\s+draw\\s+(?<draw>\\d+)\\s+cards?[.!]?"
    );
    /**
     * Matches "Return it and [CardName] to their owners' hand(s)." — chosen target plus a named card.
     * Group {@code named} — the additional card name to return.
     */
    static final Pattern FOLLOWUP_RETURN_AND_NAMED_TO_OWNERS_HAND = Pattern.compile(
        "(?i)Return\\s+it\\s+and\\s+(?<named>.+?)\\s+to\\s+their\\s+owners?'s?\\s+hands?[.!]?"
    );
    /** Matches "Return it/them to its/their owner's/owners' hand/hands." */
    static final Pattern FOLLOWUP_RETURN_TO_OWNERS_HAND = Pattern.compile(
        "(?i)Return\\s+(?:it|them)\\s+to\\s+(?:its|their)\\s+owners?'s?\\s+hands?\\.?"
    );
    /** Matches "Return it/them to your hand/hands." */
    static final Pattern FOLLOWUP_RETURN_TO_YOUR_HAND = Pattern.compile(
        "(?i)Return\\s+(?:it|them)\\s+to\\s+your\\s+hands?\\.?"
    );
    /**
     * Matches "Return all [the] [element] [targets] [control] to their owners' hands."
     * Named groups: {@code element}, {@code targets}, {@code control}.
     */
    static final Pattern ALL_RETURN_TO_HAND_PATTERN = Pattern.compile(
        "(?i)Return\\s+all\\s+(?:the\\s+)?" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<targets>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?)?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+to\\s+(?:(?:its|their)\\s+owner(?:'s|s')?\\s+hands?|your\\s+hand)[.!]?"
    );
    /**
     * Matches "Choose any number of [Forwards[/and Monsters]/Backups/Characters]
     * [opponent controls | you control | &lt;none&gt;].
     * [Return them to their owners' hands.]"
     *
     * <p>The control clause and the return sentence are both optional so the pattern covers
     * abbreviated forms (e.g. Zell/Vivi ETF) as well as the full explicit version.
     */
    static final Pattern CHOOSE_ANY_NUMBER_RETURN_TO_HAND = Pattern.compile(
        "(?i)Choose\\s+any\\s+number\\s+of\\s+" +
        "(?<types>Forwards?(?:\\s+and\\s+Monsters?)?|Monsters?(?:\\s+and\\s+Forwards?)?|Backups?|Characters?)" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "[.!]?(?:\\s*Return\\s+them\\s+to\\s+their\\s+owners?'?s?\\s+hands?[.!]?)?"
    );
    /**
     * Matches "Return [name] to its owner's hand." — named card, not a pronoun or a back-reference.
     * "that Forward" is excluded with "it" and "them": read as a name it matched no card, and since
     * this is found anywhere in the text, it claimed the whole of 18-096C Leviathan and dropped the
     * cancel ahead of it.
     */
    static final Pattern RETURN_NAMED_TO_OWNERS_HAND = Pattern.compile(
        "(?i)Return\\s+(?!(?:it|them|that|this|those|these)\\b)(?!\\d+\\s)(?!the\\s+chosen\\b)(?<named>.+?)\\s+to\\s+its\\s+owner(?:'s|s')?\\s+hand[.!]?"
    );
    /** "the chosen &lt;card&gt;" — a reference back to a Choose made earlier in the ability. */
    static final Pattern CHOSEN_REFERENCE = Pattern.compile(
        "(?i)\\bthe\\s+chosen\\s+(?:Forwards?|Characters?|Backups?|Monsters?)\\b"
    );
    /**
     * "the Forward" — singular, definite, with no "chosen": after a choose earlier in the ability
     * it can only mean that card (2-051L Vaan's "If you do so, activate the Forward"). Read alone
     * it became a card named "the Forward".
     */
    static final Pattern CHOSEN_DEFINITE_REFERENCE = Pattern.compile(
        "(?i)\\bthe\\s+(?:Forward|Character|Backup|Monster)\\b"
    );
    /**
     * Matches "[You may] return N &lt;type&gt; you control to its/their owner's hand(s)." — the
     * controller picks from their own field. 10-117H / 25-096L Tidus, 6-119C Chime.
     *
     * <p>A count, not a name: {@link #RETURN_NAMED_TO_OWNERS_HAND} used to read "1 Backup you
     * control" as a card name, return nothing, and let the "When you do so" payoff run anyway.
     * Groups: {@code may}, {@code count}, {@code type}, {@code except} (26-114H Asura's "other than
     * [Self]").
     */
    static final Pattern RETURN_OWN_TYPE_TO_OWNERS_HAND = Pattern.compile(
        "(?i)^(?<may>You\\s+may\\s+)?return\\s+(?<count>\\d+)\\s+(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+" +
        "(?:other\\s+than\\s+(?<except>.+?)\\s+)?" +
        "you\\s+control\\s+to\\s+(?:its|their)\\s+owners?(?:'s|')?\\s+hands?[.!]?\\s*$"
    );
    /**
     * Matches "Return [name] to your hand." — named card, not a pronoun.  The name is limited to
     * 1–5 words ("Good King Moggle Mog XII" is the longest there is); an unbounded name lets a
     * single "Return" swallow whole sentences up to a later "… to your hand", which is how
     * Schultz 27-100R's "Return these to the top and/or bottom … add it to your hand" used to be
     * claimed here instead of by the look-at-deck parsers. Back-references ("that Summon") are
     * excluded as in {@link #RETURN_NAMED_TO_OWNERS_HAND}: 11-032C Black Mage's "return that Summon
     * to your hand after use" was claimed here and the free cast ahead of it dropped.
     */
    static final Pattern RETURN_NAMED_TO_YOUR_HAND_STANDALONE = Pattern.compile(
        "(?i)Return\\s+(?!(?:it|them|that|this|those|these)\\b)(?<named>\\S+(?:\\s+\\S+){0,4})\\s+to\\s+your\\s+hand[.!]?"
    );
    /**
     * 17-137S Rydia: "[you may] search for N Summons each with a different cost. Then, your
     * opponent selects 1 card among them and puts it into the Break Zone. Add the other to your
     * hand."
     *
     * <p>All three sentences in one pattern, anchored end to end. They are one effect — the search
     * sizes the offer, the selection splits it, and "the other" only means anything against the
     * two before it — and reading any of them alone gets it wrong: the middle sentence taken by
     * itself has no pool to select from, and the last one sent "the other" to
     * {@code returnNamedCardToYourHand} as though it were a card name.
     *
     * <p>Group: {@code count}.
     */
    static final Pattern SEARCH_SUMMONS_DIFF_COST_OPPONENT_SELECTS_ONE = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?search\\s+for\\s+(?<count>\\d+)\\s+Summons?\\s+each\\s+with\\s+a\\s+" +
        "different\\s+cost\\.\\s*Then,?\\s*your\\s+opponent\\s+selects\\s+1\\s+card\\s+among\\s+them\\s+" +
        "and\\s+puts\\s+it\\s+into\\s+the\\s+Break\\s+Zone\\.\\s*" +
        "Add\\s+the\\s+other\\s+to\\s+your\\s+hand[.!]?\\s*$",
        Pattern.DOTALL
    );
    /**
     * Matches "Add [name] to your hand." — a named card, not a pronoun, a count or a backward
     * reference. Used for break-zone-origin abilities.
     *
     * <p>"the other", "the former" and their kin are excluded for the same reason "it" and "them"
     * are: the name group feeds {@code returnNamedCardToYourHand}, which searches for a card of
     * that literal name. 17-137S Rydia's "Add the other to your hand." was claiming her whole
     * ability and then looking for a card called "the other" — the search, the opponent's
     * selection and the Break Zone put all discarded with it. Leaving the ability unparsed is the
     * honest answer until the two-player select behind it exists. "that" points back the same way:
     * 24-092R Gau's "add that Monster to your hand" looked for a card called "that Monster".
     *
     * <p>The excluded words are {@link #DEPENDS_ON_PREVIOUS_SENTENCE}'s backward-reference list.
     * Every other corpus printing of "Add the … to your hand" is already claimed by a more
     * specific parser, so nothing but Rydia reaches this.
     */
    static final Pattern ADD_NAMED_TO_YOUR_HAND = Pattern.compile(
        "(?i)\\bAdd\\s+(?!(?:it|them|that|\\d|up\\s+to)\\b)" +
        "(?!the\\s+(?:other|others|rest|former|latter|first|second" +
        "|chosen|revealed|added|removed|discarded|selected)\\b)" +
        // A name crosses no sentence and picks nothing "among them": "Add up to 3 Characters of
        // cost 5 or more among them to your hand" (11-023H) is a reveal's pick, not a card name.
        "(?<named>(?:(?!\\bamong\\b)[^.!])+?)\\s+to\\s+your\\s+hand[.!]?"
    );
    /**
     * Matches "Play [name] onto [the] field [dull]" without requiring a "from Break Zone" qualifier.
     * Used for break-zone-origin abilities where the card plays itself from the BZ.
     * The name is limited to 1–3 words to avoid matching non-source cards.
     *
     * <p>The trailing lookahead is what keeps this from claiming
     * {@link #PLAY_NAMED_ONTO_FIELD_AT_END_OF_TURN}: matched with {@code find()}, the expression
     * ends before "at the end of the turn" and would resolve a delayed RFG-origin play as an
     * immediate Break-Zone one — both the timing and the zone wrong, silently.
     */
    /**
     * Matches "Search for 1 Card Name X and (remove it from the game|put it into the Break Zone).
     * [If|When] you do so, &lt;effect&gt;." — 1-093H Vanille, 20-047H Jenova Dreamweaver (removed
     * from the game), 12-029L The Emperor (Break Zone).
     *
     * <p>The search is mandatory but can still come up empty, which is what the "if you do so"
     * gates on: the deck may hold no copy of the named card. Group {@code effect} is handed back
     * to {@code parse()} rather than enumerated, so the payoff can be anything. Group {@code bz}
     * is present when the found card goes to the Break Zone, and {@code when} for "When you do so".
     */
    static final Pattern SEARCH_NAMED_RFG_THEN_IF_DO_SO = Pattern.compile(
        "(?i)^search\\s+for\\s+1\\s+Card\\s+Name\\s+(?<name>.+?)\\s+and\\s+" +
        "(?:remove\\s+it\\s+from\\s+the\\s+game|(?<bz>put\\s+it\\s+into\\s+the\\s+Break\\s+Zone))\\.\\s+" +
        "(?:(?<when>When)|If)\\s+you\\s+do\\s+so,\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * "Search for up to N Card Name X and remove them from the game. Then, draw M card(s) and place
     * K [Name] Counter(s) on [Self], for each card you removed due to this ability." — 17-130L The
     * Emperor. Both halves of the payoff are per card removed. Groups: {@code count}, {@code name},
     * {@code draw}, {@code amount}, {@code counter}, {@code oncard}.
     */
    static final Pattern SEARCH_NAMED_RFG_THEN_DRAW_AND_COUNTER_PER_CARD = Pattern.compile(
        "(?i)^search\\s+for\\s+up\\s+to\\s+(?<count>\\d+)\\s+Card\\s+Name\\s+(?<name>.+?)\\s+and\\s+" +
        "remove\\s+them\\s+from\\s+the\\s+game\\.\\s+Then,?\\s+draw\\s+(?<draw>\\d+)\\s+cards?\\s+and\\s+" +
        "place\\s+(?<amount>\\d+)\\s+(?<counter>[A-Za-z][A-Za-z ]*?)\\s+Counters?\\s+on\\s+(?<oncard>.+?),?\\s+" +
        "for\\s+each\\s+card\\s+you\\s+removed\\s+due\\s+to\\s+this\\s+ability[.!]?$"
    );
    /**
     * "Play [Self] from your Break Zone onto the field [dull] at the end of the turn." — the
     * payoff of 12-029L The Emperor's search. Read only from the search parser, like
     * {@link #RETURN_SOURCE_ONTO_FIELD}, and name-checked against the source by it. Group
     * {@code dull} is present when the card comes back dull.
     */
    static final Pattern PLAY_SOURCE_FROM_BZ_AT_END_OF_TURN = Pattern.compile(
        "(?i)^play\\s+(?<name>.+?)\\s+from\\s+your\\s+Break\\s+Zone\\s+onto\\s+the\\s+field" +
        "(?:\\s+(?<dull>dull))?\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?$"
    );

    // =========================================================================================
    // Source onto the field; source to the deck
    // =========================================================================================
    /**
     * Matches "Return [CardName] onto the field [dull]" — the payoff half of
     * {@link #SEARCH_NAMED_RFG_THEN_IF_DO_SO} on 1-093H Vanille.
     *
     * <p>Deliberately <em>not</em> folded into {@link #PLAY_SOURCE_ONTO_FIELD_PATTERN} as another
     * verb: that parser plays the card back out of the owner's Break Zone, which is right for
     * Vanille (its trigger is being put there) but wrong for the corpus's only other "return …
     * onto the field" card, 9-106R Ghis, which has just removed itself from the game and would be
     * replayed from the wrong zone. Read only from the search parser, whose own gate keeps it off
     * every text but this family's.
     */
    /**
     * "Return [Self] (onto|to) the field [dull]." — Vanille 1-093H's search payoff, and the clause
     * Calbrena 5-079H grants herself for the turn.
     *
     * <p>Both prepositions, because the two printings of the sentence disagree about it and mean no
     * different: Vanille writes "onto the field dull", Calbrena "to the field dull". Written for
     * Vanille alone the pattern missed the other by one word.
     *
     * <p>Name-checked against the carrier by its readers. Group {@code dull} is present only when
     * the card comes back dull.
     */
    static final Pattern RETURN_SOURCE_ONTO_FIELD = Pattern.compile(
        "(?i)^Return\\s+(?<name>.+?)\\s+(?:on)?to\\s+(?:the\\s+)?field(?:\\s+(?<dull>dull))?[.!]?$"
    );
    /**
     * "Play [Self] from your Break Zone onto your opponent's field." — Kain 13-073H, the corpus's
     * only card that hands itself to the other player this way.
     *
     * <p>The far-side twin of {@link #RETURN_SOURCE_ONTO_FIELD}, and kept apart from it rather
     * than folded in as an optional tail: that pattern ends at "field", so an optional
     * "onto your opponent's field" tail would have to be threaded through a reader whose whole
     * contract is "back where it came from". Which side the card lands on is the effect.
     *
     * <p>Name-checked against the carrier by its reader. Group {@code name}.
     */
    static final Pattern PLAY_SOURCE_FROM_BZ_ONTO_OPP_FIELD = Pattern.compile(
        "(?i)^Play\\s+(?<name>.+?)\\s+from\\s+your\\s+Break\\s+Zone\\s+onto\\s+" +
        "your\\s+opponent's\\s+field[.!]?$"
    );
    static final Pattern PLAY_SOURCE_ONTO_FIELD_PATTERN = Pattern.compile(
        "(?i)\\bPlay\\s+(?<name>\\S+(?:\\s+\\S+){0,2})\\s+onto\\s+(?:the\\s+)?field(?:\\s+(?<dull>dull))?" +
        "(?!\\s+at\\s+(?:the\\s+)?end\\s+of)[.!]?"
    );
    /**
     * "Play [Self] onto the field. When [Self] enters the field, [effect]." — 26-122H Ardyn. Anchored.
     * Groups: {@code name}, {@code name2} (each must name the source), {@code dull}, {@code inner}.
     */
    static final Pattern PLAY_SOURCE_THEN_WHEN_IT_ENTERS = Pattern.compile(
        "(?is)^Play\\s+(?<name>[^.]+?)\\s+onto\\s+the\\s+field(?:\\s+(?<dull>dull))?\\.\\s+" +
        "When\\s+(?<name2>[^.,]+?)\\s+enters\\s+the\\s+field,\\s*(?<inner>.+)$"
    );
    /**
     * "if 1 or more X Counters are placed on [Self], remove 1 X Counter from [Self]. Then, if
     * there are no X Counters on [Self], play [Self] onto the field" — 16-067L Aerith's Reraise
     * countdown, used while she is removed from the game. Anchored end to end: read with find(),
     * the trailing "play Aerith onto the field" was claimed alone and ran every Main Phase 1.
     * Groups: {@code counter}, and {@code n1}–{@code n4} (each must name the source).
     */
    static final Pattern COUNTER_COUNTDOWN_THEN_PLAY_SOURCE = Pattern.compile(
        "(?i)^if\\s+1\\s+or\\s+more\\s+(?<counter>[\\w' -]+?)\\s+Counters?\\s+(?:is|are)\\s+placed\\s+on\\s+" +
        "(?<n1>[^,.]+?),\\s+remove\\s+1\\s+\\k<counter>\\s+Counters?\\s+from\\s+(?<n2>[^,.]+?)[.!]\\s+" +
        "Then,\\s+if\\s+there\\s+are\\s+no\\s+\\k<counter>\\s+Counters?\\s+(?:placed\\s+)?on\\s+(?<n3>[^,.]+?),\\s+" +
        "play\\s+(?<n4>[^,.]+?)\\s+onto\\s+the\\s+field[.!]?\\s*$"
    );
    /**
     * "Break all … . You receive damage equal to the number of Forwards broken by this effect." —
     * 3-147L Zodiark. Group {@code sweep} is the break sentence, read by the sweep parser.
     */
    static final Pattern BREAK_ALL_THEN_SELF_DAMAGE_PER_BROKEN = Pattern.compile(
        "(?i)^(?<sweep>Break\\s+all\\s+[^.]+[.!])\\s+You\\s+receive\\s+damage\\s+equal\\s+to\\s+the\\s+" +
        "number\\s+of\\s+Forwards\\s+broken\\s+by\\s+this\\s+effect[.!]?$"
    );
    /**
     * "&lt;effect&gt;. At the end of the turn, break [Self]." — 17-013C Berserker. Groups {@code head}
     * (the effect) and {@code name} (checked against the source).
     */
    static final Pattern THEN_BREAK_SELF_AT_END_OF_TURN = Pattern.compile(
        "(?is)^(?<head>.+[.!])\\s+At\\s+the\\s+end\\s+of\\s+(?:the|this)\\s+turn,\\s+break\\s+" +
        "(?<name>[^.!]+?)[.!]?$"
    );
    /**
     * A leading "reveal any number of X from your hand. When you reveal …" — a payoff gated on how
     * many cards were revealed. Read only by the trigger layer's reveal shapes; anything else
     * reaching {@code parse()} is declined (see {@code whenYouDoSoPrimaryUnread}).
     */
    static final Pattern LEADING_REVEAL_ANY_FROM_HAND_GATED = Pattern.compile(
        "(?i)^reveal\\s+any\\s+number\\s+of\\s+[^.]+?\\s+from\\s+your\\s+hand[.!]\\s+When\\s+you\\s+reveal\\b"
    );
    /**
     * A search, a reveal or a selection by name (14-101R Ultros) earlier in the text, which makes a
     * following "play it onto the field" refer to the found card rather than to the ability's source.
     */
    static final Pattern SEARCHED_OR_REVEALED_CARD = Pattern.compile(
        "(?i)\\b(?:search\\s+for|reveal|select\\s+\\d+\\s+Card\\s+Name)\\b"
    );
    /**
     * A "play it onto the field" whose "it" is a card under test ("If it is a Fire Forward …") or
     * whose play replaces something else ("… instead"). Either way "it" is a card an earlier
     * sentence chose, never the ability's source — 17-009C Samurai played itself from the Break
     * Zone when its rider on the chosen card went unread.
     */
    static final Pattern IT_IS_TESTED_OR_REPLACED = Pattern.compile(
        "(?i)\\bif\\s+it\\s+is\\b|\\binstead\\b"
    );
    /**
     * Matches "If its power has become N or less/more, return [name] to your/its owner's hand."
     * Groups: {@code threshold} — power value; {@code cmp} — "less" or "more";
     * {@code name} — card name; {@code toowner} — non-null when "its owner's hand".
     */
    static final Pattern CONDITIONAL_POWER_RETURN = Pattern.compile(
        "(?i)If\\s+its?\\s+power\\s+has\\s+become\\s+(?<threshold>\\d+)\\s+or\\s+(?<cmp>less|more),\\s+" +
        "return\\s+(?<name>.+?)\\s+to\\s+(?:(?<toowner>its\\s+owner(?:'s|s')?)\\s+|your\\s+)hand[.!]?"
    );
    /**
     * Matches "Put [CardName] at the bottom of its owner's deck." — self-referential standalone,
     * used when a card sends itself to the bottom of the deck as part of an ability chain. Also
     * the older "Place [CardName] at the bottom of your deck." (4-054L Onion Knight), whose "If you
     * do so" payoff is gated by tryParseWhenYouDoSoSequence on this half having found the card.
     * Group: {@code name} — the card name (must equal source.name()).
     */
    static final Pattern PUT_SOURCE_TO_BOTTOM_OF_DECK = Pattern.compile(
        "(?i)(?:Put|Place)\\s+(?<name>.+?)\\s+at\\s+the\\s+bottom\\s+of\\s+(?:its\\s+owner's|your)\\s+deck[.!]?"
    );
    /**
     * Matches "Put [CardName] on top of its owner's deck." — the deck-top twin of
     * {@link #PUT_SOURCE_TO_BOTTOM_OF_DECK}, used when a card sends <em>itself</em> back to the top
     * of the deck (Fiona 16-118C, whose "chosen by your opponent's Summons or abilities" trigger
     * lets its controller pull it out of the way).
     * Group: {@code name} — the card name (must equal source.name()).
     *
     * <p>Distinct from {@link #FOLLOWUP_PUT_TOP_OF_DECK}, which spells its subject "it" and belongs
     * to a preceding choose. The two cannot collide: this one names a card, that one a pronoun.
     */
    static final Pattern PUT_SOURCE_ON_TOP_OF_DECK = Pattern.compile(
        "(?i)Put\\s+(?<name>.+?)\\s+on\\s+top\\s+of\\s+its\\s+owner's\\s+deck[.!]?"
    );
    /**
     * "Put [Self] on top of its owner's deck and shuffle your deck. [rest]" — 19-089H Gau, whose rest
     * is "Draw 1 card." Anchored; {@code rest} is absent when nothing follows.
     */
    static final Pattern PUT_SOURCE_ON_TOP_OF_DECK_AND_SHUFFLE = Pattern.compile(
        "(?i)^Put\\s+(?<name>.+?)\\s+on\\s+top\\s+of\\s+its\\s+owner's\\s+deck\\s+and\\s+shuffle\\s+your\\s+deck[.!]?" +
        "(?:\\s+(?<rest>\\S.*))?$",
        Pattern.DOTALL
    );

    // =========================================================================================
    // Reveal and play from the top of the deck
    // =========================================================================================
    /**
     * Matches "Reveal the top N cards of your deck. Play 1 Card Name X of cost M or less among
     * them onto the field and return the other cards to the bottom of your deck in any order."
     * Groups: {@code n}, {@code cardname}, {@code maxcost}.
     */
    static final Pattern REVEAL_PLAY_NAMED_MAX_COST_REST_BOTTOM = Pattern.compile(
        "(?i)reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Play\\s+1\\s+Card\\s+Name\\s+(?<cardname>.+?)\\s+of\\s+cost\\s+(?<maxcost>\\d+)\\s+or\\s+less\\s+" +
        "among\\s+them\\s+onto\\s+(?:the\\s+)?field\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?"
    );
    /**
     * Matches "Reveal the top N cards of your deck. Play up to M Card Name X or Job Y of cost C
     * or less among them onto the field and return the other cards to the bottom of your deck in
     * any order." — combined Card-Name-or-Job filter with a cost ceiling (e.g. Moogle (XIV)).
     * Groups: {@code n}, {@code max}, {@code cardname}, {@code job}, {@code maxcost}.
     */
    static final Pattern REVEAL_PLAY_NAMED_OR_JOB_MAX_COST_REST_BOTTOM = Pattern.compile(
        "(?i)reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Play\\s+(?:up\\s+to\\s+)?(?<max>\\d+)\\s+Card\\s+Name\\s+(?<cardname>.+?)\\s+or\\s+Job\\s+(?<job>.+?)\\s+" +
        "of\\s+cost\\s+(?<maxcost>\\d+)\\s+or\\s+less\\s+" +
        "among\\s+them\\s+onto\\s+(?:the\\s+)?field\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?"
    );
    /**
     * Matches "Select 1 card type. Turn over one card at a time from the top of your deck until
     * a selected type is revealed. Add it to your hand. Then, shuffle the other cards revealed
     * and return them to the bottom of your deck."
     */
    static final Pattern FLIP_UNTIL_TYPE_TO_HAND_REST_SHUFFLE_BOTTOM = Pattern.compile(
        "(?i)select\\s+1\\s+card\\s+type[.]?\\s+" +
        "Turn\\s+over\\s+one\\s+card\\s+at\\s+a\\s+time\\s+from\\s+the\\s+top\\s+of\\s+your\\s+deck\\s+" +
        "until\\s+a\\s+selected\\s+type\\s+is\\s+revealed[.]?\\s+" +
        "Add\\s+it\\s+to\\s+your\\s+hand[.]?\\s+" +
        "Then,?\\s+shuffle\\s+the\\s+other\\s+cards?\\s+revealed\\s+and\\s+return\\s+them\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck[.!]?"
    );
    /**
     * Matches "Turn over one card at a time from the top of your deck until a [Element] or
     * [Element] card is revealed. Add it to your hand. Then, shuffle the other cards [revealed]
     * and return them to the bottom of your deck."
     *
     * <p>The element sibling of {@link #FLIP_UNTIL_TYPE_TO_HAND_REST_SHUFFLE_BOTTOM}, which the
     * two cannot share: that one is gated on a "Select 1 card type." prefix and matches on the
     * type the player named, while these state both elements in the text and prompt for nothing.
     *
     * <p>Twelve cards in the corpus, one per adjacent element pair — the FFCC cycle (11-020C
     * Lilty through 11-112C Clavat) and the FFIII job cycle (13-005C Black Mage through 13-092C
     * Sage). The two printings differ by one word: the 11- cards say "shuffle the other cards",
     * the 13- cards "shuffle the other cards revealed", hence the optional group.
     *
     * <p>Groups: {@code elem1}, {@code elem2} — the two accepted elements.
     */
    static final Pattern FLIP_UNTIL_ELEMENT_TO_HAND_REST_SHUFFLE_BOTTOM = Pattern.compile(
        "(?i)Turn\\s+over\\s+one\\s+card\\s+at\\s+a\\s+time\\s+from\\s+the\\s+top\\s+of\\s+your\\s+deck\\s+" +
        "until\\s+an?\\s+(?<elem1>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+or\\s+" +
        "(?<elem2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+card\\s+is\\s+revealed[.!]?\\s+" +
        "Add\\s+it\\s+to\\s+your\\s+hand[.!]?\\s+" +
        "Then,?\\s+shuffle\\s+the\\s+other\\s+cards?(?:\\s+revealed)?\\s+and\\s+" +
        "return\\s+them\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck[.!]?"
    );
    /**
     * Matches "Turn over one card at a time from the top of your deck until [a | N] [Type][s]
     * [of cost C or less] [other than Card Name X] (is|are) revealed. Play (it|them) onto the
     * field. Then, shuffle the other cards [revealed] and return them to the bottom of your deck."
     *
     * <p>The play-onto-field arm of the flip-until family, whose two other arms
     * ({@link #FLIP_UNTIL_TYPE_TO_HAND_REST_SHUFFLE_BOTTOM} and
     * {@link #FLIP_UNTIL_ELEMENT_TO_HAND_REST_SHUFFLE_BOTTOM}) put the card found into hand.
     * Two printings: 7-106L Agrias digs for one Character of cost 3 or less, and 20-001R Ardyn
     * for two Characters that are not another Ardyn.
     *
     * <p>Both had been claimed by {@code tryParsePlaySourceOntoField}, which scans with
     * {@code find()}: it read "Play it onto the field", resolved the "it" to the ability's own
     * source and tried to return that card from the Break Zone. So this must be dispatched
     * <b>ahead of</b> that parser, not merely alongside the rest of its own family.
     *
     * <p>Groups: {@code count} (absent for the "a"/"an" singular), {@code type},
     * {@code maxcost}, {@code exclude}.
     */
    static final Pattern FLIP_UNTIL_CHARACTERS_PLAY_ONTO_FIELD_REST_SHUFFLE_BOTTOM = Pattern.compile(
        "(?i)^\\s*Turn\\s+over\\s+one\\s+card\\s+at\\s+a\\s+time\\s+from\\s+the\\s+top\\s+of\\s+your\\s+deck\\s+" +
        "until\\s+(?:an?|(?<count>\\d+))\\s+" +
        "(?<type>Forward|Backup|Monster|Character)s?\\s+" +
        "(?:of\\s+cost\\s+(?<maxcost>\\d+)\\s+or\\s+less\\s+)?" +
        "(?:other\\s+than\\s+Card\\s+Name\\s+(?<exclude>.+?)\\s+)?" +
        "(?:is|are)\\s+revealed[.!]?\\s+" +
        "Play\\s+(?:it|them)\\s+onto\\s+the\\s+field[.!]?\\s+" +
        "Then,?\\s+shuffle\\s+the\\s+other\\s+cards?(?:\\s+revealed)?\\s+and\\s+" +
        "return\\s+them\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck[.!]?\\s*$"
    );
    /**
     * Matches "Shuffle your deck. Then, reveal the top N cards of your deck.
     * Play 1 Card Name [name] among them onto the field and return the other cards to the
     * bottom of your deck in any order." — used as the 'when you do so' followup on self-bounce
     * abilities that search for a named card.
     * Groups: {@code n} (reveal count), {@code cardname} (card name to play).
     */
    static final Pattern SHUFFLE_THEN_REVEAL_PLAY_NAMED_REST_BOTTOM = Pattern.compile(
        "(?i)shuffle\\s+your\\s+deck[.]?\\s+Then,?\\s+" +
        "reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.]?\\s+" +
        "Play\\s+1\\s+Card\\s+Name\\s+(?<cardname>.+?)\\s+among\\s+them\\s+onto\\s+(?:the\\s+)?field\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?" +
        // 15-109R Ultros's use restriction trails it; enforced by UseConditions, not here.
        "(?:\\s+You\\s+can\\s+only\\s+use\\s+this\\s+ability\\b[^.]*[.!]?)?\\s*"
    );
    /**
     * Matches "Reveal the top N cards of your deck. Play up to M [Category X] [Job Y] [Type] among
     * them onto the field and return the other cards to the bottom of your deck in any order."
     * <ul>
     *   <li>{@code n}        — number of cards to reveal</li>
     *   <li>{@code max}      — maximum cards to play onto the field ("up to M")</li>
     *   <li>{@code category} — optional category filter — 14-093H Luso's "Category FFTA2"</li>
     *   <li>{@code job}      — optional Job filter — 7-049H Kelger's "Job Dawn Warrior"</li>
     *   <li>{@code type}     — card type filter: Forward, Backup, Monster, or Character</li>
     * </ul>
     *
     * <p>The type noun is optional, because a Job can stand in for it: Kelger prints "Play 1 Job
     * Dawn Warrior among them" and names no card type at all. Every filter being optional would
     * let a bare "Play 1 among them" match, so the parser declines unless at least one is present —
     * the guard has to live there rather than here, since a regex that required "one of three
     * optional groups" would have to spell out every combination.
     *
     * <p>The Job group is lazy and bounded by what follows it, which is what lets a multi-word Job
     * work: "Dawn Warrior" is reached by expanding past "Dawn" once the optional type slot declines
     * to match "Warrior".
     */
    static final Pattern REVEAL_PLAY_TYPE_ONTO_FIELD_REST_BOTTOM = Pattern.compile(
        "(?i)reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        // {@code upto} is captured, not just tolerated: "Play 1 Forward" is an instruction and
        // "Play up to 1 Forward" is an offer, and the printed words are the only thing telling
        // them apart. Dropping the group let a player decline a play their card demanded.
        "Play\\s+(?<upto>up\\s+to\\s+)?(?<max>\\d+)\\s+" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?:Job\\s+(?<job>.+?)\\s+)?" +
        "(?:(?<type>Forward|Backup|Monster|Character)s?\\s+)?" +
        "among\\s+them\\s+onto\\s+(?:the\\s+)?field\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?$"
    );
    /** Matches "reveal 1 &lt;Element&gt; card from your hand. If you do so, draw N card(s)." */
    static final Pattern REVEAL_ELEMENT_CARD_FROM_HAND_IF_SO_DRAW = Pattern.compile(
        "(?i)^\\s*reveal\\s+1\\s+(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+card\\s+from\\s+your\\s+hand[.]?\\s+" +
        "If\\s+you\\s+do\\s+so,?\\s+draw\\s+(?<draw>\\d+)\\s+cards?[.]?\\s*$"
    );
    /**
     * "Reveal the top N cards of your deck. Play up to M [Element] Type of cost C or less among
     * them onto the field, and &lt;what happens to the rest&gt;."
     *
     * <p>The remainder goes to the bottom of the deck on every card in this family except 26-053L
     * Bartz, which adds it to hand instead — a strictly better outcome, so the two cannot share a
     * destination. Group {@code resthand} is non-null for the hand form and null for the rest.
     *
     * <p>The element filter admits a second alternative, spelled by repeating the type —
     * "Play up to 1 Wind Character or Earth Character of cost 5 or less" (14-128H Prishe, the only
     * printing in this family with two). Groups {@code element2} and {@code type2} carry it, and
     * the caller requires {@code type2} to equal {@code type}: no printing crosses types here, and
     * declining an unseen "Wind Forward or Earth Backup" is better than guessing which type the
     * cost ceiling belongs to. The optional run needs "&lt;Type&gt; or &lt;Element&gt;" to match, a
     * sequence the single-element wording never contains, so it cannot claim one of those.
     */
    static final Pattern REVEAL_PLAY_ELEMENT_TYPE_COST_ONTO_FIELD_REST_BOTTOM = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        // Captured for the same reason as its sibling above: the absent "up to" is what makes
        // 16-070L Kirin's "Play 1 Forward of cost 4" a thing she has to do.
        // "any number of" — 23-070H Hythlodaeus, the one printing without a count.
        "Play\\s+(?:(?<anynum>any\\s+number\\s+of)|(?<upto>up\\s+to\\s+)?(?<max>\\d+))\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:(?<type2>Forward|Backup|Monster|Character)s?\\s+or\\s+" +
            "(?<element2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        // "or less" is optional because two printings state a cost and stop — 16-070L Kirin's
        // "Play 1 Forward of cost 4" and 21-121L Warrior of Light's "up to 2 Characters of cost 3".
        // Group {@code costless} is what tells them apart, and the caller must read it: without it
        // both would be taken as ceilings and could play something cheaper than the card allows.
        // The whole cost clause is optional too: 23-070H Hythlodaeus names none.
        "(?<type>Forward|Backup|Monster|Character)s?" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+|X)(?<costless>\\s+or\\s+less)?)?\\s+" +
        "among\\s+them\\s+onto\\s+(?:the\\s+)?field[,.]?\\s+" +
        "(?:" +
            // Split from the ordered ending below rather than sharing its branch: this one
            // randomises the leftovers and that one lets the player arrange them, so they cannot
            // resolve to the same RevealRest. No corpus card exercised the difference until Vaan
            // 10-133S parsed, which is why one branch used to serve both.
            "(?<restshuffle>Then,?\\s+shuffle\\s+the\\s+other\\s+cards?(?:\\s+revealed)?\\s+and" +
            "\\s+return\\s+them\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck" +
            // Tolerated but not meaningful: no printed card says both "shuffle" and "in any
            // order", and if one ever does the shuffle wins — a randomised pile has no order for
            // the player to set.
            "(?:\\s+in\\s+any\\s+order)?)" +
        "|" +
            "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck" +
            "(?:\\s+in\\s+any\\s+order)?" +
        "|" +
            "(?<resthand>and\\s+add\\s+the\\s+other\\s+cards?\\s+to\\s+your\\s+hand)" +
        "|" +
            // 15-130H Nox Suzaku. "the rest of the cards" rather than "the other cards" — the
            // only wording this disposal is printed with, so it is not shared with the two above.
            "(?<restbz>and\\s+put\\s+the\\s+rest\\s+of\\s+the\\s+cards?\\s+into\\s+the\\s+Break\\s+Zone)" +
        ")[.!]?\\s*$"
    );
    /**
     * "Reveal the top N cards of your deck. Play 1 [Type] of cost C or less [other than
     * Multi-Element] or 1 Card Name X of cost D or less among them onto the field and return the
     * other cards to the bottom of your deck in any order." (Syldra 29-101H.)
     *
     * <p>Two alternatives, each carrying its own cost ceiling — which is what keeps it apart from
     * {@link #REVEAL_PLAY_NAMED_OR_JOB_MAX_COST_REST_BOTTOM}, where the Card Name and the Job share
     * one. Exactly one card is played, whichever branch it comes from.
     *
     * <p>Both are fully anchored and both consume the whole sentence, so neither this nor
     * {@link #REVEAL_PLAY_ELEMENT_TYPE_COST_ONTO_FIELD_REST_BOTTOM} can claim the other's text:
     * that one ends at "among them", where this one is still reading a second alternative.
     */
    static final Pattern REVEAL_PLAY_TYPE_COST_OR_NAMED_COST_REST_BOTTOM = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Play\\s+1\\s+(?<type>Forward|Backup|Monster|Character)s?\\s+" +
        "of\\s+cost\\s+(?<typecost>\\d+)\\s+or\\s+less" +
        "(?:\\s+other\\s+than\\s+(?<except>Multi-Element))?\\s+" +
        "or\\s+1\\s+Card\\s+Name\\s+(?<cardname>.+?)\\s+of\\s+cost\\s+(?<namecost>\\d+)\\s+or\\s+less\\s+" +
        "among\\s+them\\s+onto\\s+(?:the\\s+)?field\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?\\s*$"
    );

    // =========================================================================================
    // Put on the top or bottom of the deck
    // =========================================================================================
    /** Matches "Put it at the top or bottom of its owner's deck." — player chooses placement. Also handles "Your opponent puts it…" */
    static final Pattern FOLLOWUP_PUT_TOP_OR_BOTTOM_OF_DECK = Pattern.compile(
        "(?i)(?:Your\\s+opponent\\s+puts?\\s+it|Put\\s+it)\\s+at\\s+the\\s+top\\s+or\\s+bottom\\s+of\\s+its\\s+owner's\\s+deck\\.?"
    );
    /**
     * Matches "Put it at the bottom of its owner's deck." Also handles "Your opponent puts it...",
     * the plural "them ... their owner's deck" (Belgemine 24-052L), and a trailing "in any order".
     *
     * <p>Singular and plural are kept loose rather than paired: "it" goes with "its" and "them"
     * with "their" on every printing, so insisting on the agreement would only buy the ability to
     * reject text no card prints, at the price of two branches to order. "In any order" is matched
     * and then ignored, the way every other bottom-of-deck wording in this file treats it — the
     * cards land on the bottom either way, and deck order below the top is hidden.
     */
    static final Pattern FOLLOWUP_PUT_BOTTOM_OF_DECK = Pattern.compile(
        "(?i)(?:Your\\s+opponent\\s+puts?|Put)\\s+(?:it|them)\\s+at\\s+the\\s+bottom\\s+of\\s+" +
        "(?:its|their)\\s+owner'?s?'?\\s+deck(?:\\s+in\\s+any\\s+order)?\\.?"
    );
    /** Matches "Put it on top of its owner's deck." Also handles "Your opponent puts it…" */
    static final Pattern FOLLOWUP_PUT_TOP_OF_DECK = Pattern.compile(
        "(?i)(?:Your\\s+opponent\\s+puts?\\s+it|Put\\s+it)\\s+on\\s+top\\s+of\\s+its\\s+owner's\\s+deck\\.?"
    );
    /**
     * Matches "Put it/them on (the) top of your deck[ in any order]." — the followup of a choose
     * that reaches into a Break Zone, where "your deck" rather than "its owner's deck" is the
     * destination (26-077R Noctis, 3-118H Odin, 26-067H).
     *
     * <p>Distinct from {@link #FOLLOWUP_PUT_TOP_OF_DECK}, which returns a card already on the
     * field to whichever player owns it.  Group {@code may} is present for the optional form
     * ("You may put it on top of your deck").
     */
    static final Pattern FOLLOWUP_PUT_TOP_OF_YOUR_DECK = Pattern.compile(
        "(?i)(?<may>You\\s+may\\s+)?Put\\s+(?:it|them)\\s+on\\s+(?:the\\s+)?top\\s+of\\s+your\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?\\.?"
    );
    /**
     * Matches "Put/Place it/them at the bottom of your deck[ in any order]." — the bottom-of-deck
     * twin of {@link #FOLLOWUP_PUT_TOP_OF_YOUR_DECK}, and like it the followup of a choose that
     * reaches into a Break Zone rather than onto the field (11-123R Yunalesca, 24-094C Corsair).
     * Both "put" and "place" appear in the corpus for this destination.
     *
     * <p>Distinct from {@link #FOLLOWUP_PUT_BOTTOM_OF_DECK}, which sends a card already on the
     * field back to whichever player owns it.  Group {@code may} is present for the optional form.
     *
     * <p>The trailing {@code (?!\s+and\b)} keeps the compound wording out — see
     * {@link #FOLLOWUP_PUT_BOTTOM_OF_YOUR_DECK_AND_THEN}, which claims that instead.  Without the
     * lookahead this pattern would match under {@code find()} and silently drop the second effect.
     */
    static final Pattern FOLLOWUP_PUT_BOTTOM_OF_YOUR_DECK = Pattern.compile(
        "(?i)(?<may>You\\s+may\\s+)?(?:Put|Place)\\s+(?:it|them)\\s+(?:at|on)\\s+the\\s+bottom\\s+of\\s+your\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?\\.?(?!\\s+and\\b)"
    );
    /**
     * Matches "Put/Place it/them at the bottom of your deck and [effect]." — 15-065C Scholar's
     * "Place it at the bottom of your deck <em>and put the top card of your deck into the Break
     * Zone</em>", where a second effect rides in the same clause rather than in its own sentence,
     * so the resolver's ". " sentence split never separates the two.
     *
     * <p>{@code also} is handed to {@link ActionResolver#parse}, so this only takes effect when
     * that trailing effect has a parser of its own; anything else falls through to the
     * unimplemented-followup warning rather than being half-applied.
     *
     * <p>Order against {@link #FOLLOWUP_PUT_BOTTOM_OF_YOUR_DECK} is not load-bearing — that
     * pattern's lookahead already declines this text — but the two are kept adjacent at every
     * call site so the pair reads as one decision.
     */
    static final Pattern FOLLOWUP_PUT_BOTTOM_OF_YOUR_DECK_AND_THEN = Pattern.compile(
        "(?i)(?:Put|Place)\\s+(?:it|them)\\s+(?:at|on)\\s+the\\s+bottom\\s+of\\s+your\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?\\s+and\\s+(?<also>\\S.*?)[.!]?\\s*$"
    );
    /**
     * Matches "If its power is equal to or less/more than [SourceName]'s power, put it on top of
     * its owner's deck." — Wakka-style conditional bounce whose threshold is the source card's power.
     * Groups: {@code sourcename} — name of the card providing the power threshold;
     *         {@code cmp} — "less" or "more".
     */
    static final Pattern FOLLOWUP_IF_POWER_CMP_SOURCE_PUT_ON_DECK_TOP = Pattern.compile(
        "(?i)If\\s+its?\\s+power\\s+is\\s+equal\\s+to\\s+or\\s+(?<cmp>less|more)\\s+than\\s+" +
        "(?<sourcename>.+?)'s\\s+power[,.]?\\s+put\\s+it\\s+on\\s+top\\s+of\\s+its\\s+owner's\\s+deck[.!]?"
    );
    /**
     * Matches "Put it under the top [N] card(s) of its owner's/your deck."
     * Group {@code numword} — present only when a number word precedes "cards" (currently only "four").
     */
    static final Pattern FOLLOWUP_PUT_UNDER_TOP_OF_DECK = Pattern.compile(
        "(?i)Put\\s+it\\s+under\\s+the\\s+top\\s+(?<numword>four\\s+)?cards?\\s+of\\s+(?:its\\s+owner's|your)\\s+deck\\.?"
    );

    // =========================================================================================
    // Cannot attack / must attack; quoted grants
    // =========================================================================================
    /**
     * Matches "it/they cannot attack this turn", and the quoted-grant wording that says the
     * same thing — 17-078R The Night Dancer's {\\code It gains "This Forward cannot attack."
     * until the end of the turn.}
     *
     * <p>The quoted arm requires the period and closing quote immediately after "attack", so
     * it cannot claim the "cannot attack or block" grant handled by
     * {\\link #FOLLOWUP_CANNOT_ATTACK_OR_BLOCK}. That matters because this pattern is checked
     * first and both scan with {\\code find()}.
     */
    static final Pattern FOLLOWUP_CANNOT_ATTACK = Pattern.compile(
        "(?i)(?:it|they)\\s+(?:" +
            "cannot\\s+attack\\s+this\\s+turn" +
            "|gains\\s+\"This\\s+(?:Forward|Character|Backup|Monster)\\s+cannot\\s+attack\\.\"\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn" +
        ")\\.?"
    );
    /**
     * Matches "it/they cannot attack until the end of your opponent's / the next turn", and the
     * quoted-grant wording that says the same thing — 7-061H Wind Drake.
     *
     * <p>The attack-only sibling of {@link #FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_PERSISTENT}, and it
     * stands apart from {@link #FOLLOWUP_CANNOT_ATTACK} for the reason that one stands apart from
     * the one-turn or-block form: the duration is the whole difference, and the shorter pattern
     * pins itself to "this turn" so neither can claim the other under {@code find()}.
     */
    static final Pattern FOLLOWUP_CANNOT_ATTACK_PERSISTENT = Pattern.compile(
        "(?i)(?:it|they)\\s+(?:" +
            "cannot\\s+attack\\s+until\\s+the\\s+end\\s+of\\s+" +
                "(?:your\\s+opponent's|the\\s+next)\\s+turn" +
            "|gains?\\s+\"This\\s+(?:Forward|Character|Backup|Monster)\\s+cannot\\s+attack\\.\"\\s+until\\s+the\\s+end\\s+of\\s+" +
                "(?:your\\s+opponent's|the\\s+next)\\s+turn" +
        ")\\.?"
    );
    /**
     * Gestahlian Empire Cid 11-026H's followup: "Select 1 Counter placed on it, and place 1
     * additional Counter of the same type as the selected Counter on that Monster."
     *
     * <p>Which counter is duplicated is a decision, not something the text names — the card may be
     * carrying several kinds — so this pattern captures nothing and the primitive it dispatches to
     * does the asking.
     */
    static final Pattern FOLLOWUP_SELECT_COUNTER_AND_ADD_SAME_TYPE = Pattern.compile(
        "(?i)^Select\\s+1\\s+Counter\\s+placed\\s+on\\s+it,?\\s+and\\s+place\\s+1\\s+additional\\s+" +
        "Counter\\s+of\\s+the\\s+same\\s+type\\s+as\\s+the\\s+selected\\s+Counter\\s+on\\s+that\\s+" +
        "(?:Monster|Forward|Backup|Character)[.!]?$"
    );

    /**
     * Naja Salaheem 14-050R's followup: "Select 1 Counter placed on it. Double all Counters of the
     * same type as the selected Counter on that Character."
     *
     * <p>The sibling of {@link #FOLLOWUP_SELECT_COUNTER_AND_ADD_SAME_TYPE} and captures nothing for
     * the same reason: which type is doubled is a decision the card leaves to the player. The two
     * differ only in how much they add — one more counter there, the pile again here — so they get
     * separate patterns rather than one with an optional tail.
     */
    static final Pattern FOLLOWUP_SELECT_COUNTER_AND_DOUBLE_SAME_TYPE = Pattern.compile(
        "(?i)^Select\\s+1\\s+Counter\\s+placed\\s+on\\s+it[.,]?\\s+Double\\s+all\\s+Counters\\s+of\\s+the\\s+" +
        "same\\s+type\\s+as\\s+the\\s+selected\\s+Counter\\s+on\\s+that\\s+" +
        "(?:Monster|Forward|Backup|Character)[.!]?$"
    );
    /** Matches "it must attack this turn if possible". */
    static final Pattern FOLLOWUP_MUST_ATTACK = Pattern.compile(
        "(?i)it\\s+must\\s+attack\\s+this\\s+turn\\s+if\\s+possible\\.?"
    );
    /**
     * Matches Azul 23-077H's followup: "Until the end of the turn, it gains "[quoted]" and [Self]
     * gains +N power." — one clause hands the chosen Forward a quoted ability, the next pays the
     * activating card for it.
     *
     * <p>Kept as one pattern rather than a grant plus a secondary because the sentence never
     * breaks: the only ". " in it sits inside the quotation, so the choose chain's quote-aware
     * split leaves the whole thing as the primary followup. Groups: {@code quoted} — the granted
     * clause; {@code self} — the card being paid, checked against the source's own name by the
     * caller; {@code amount} — the power it gains.
     */
    static final Pattern FOLLOWUP_GAINS_QUOTED_EOT_AND_SELF_POWER_BOOST = Pattern.compile(
        "(?i)^Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+it\\s+gains\\s+" +
        "\"(?<quoted>[^\"]+)\"\\s+and\\s+(?<self>[^\"]+?)\\s+gains\\s+" +
        "\\+(?<amount>\\d+)\\s+power[.!]?$");
    /**
     * Tulien 21-072H's followup: "Until the end of the turn, it gains "[quoted]" and "[quoted]"."
     * — two compulsions handed to the chosen Forward in one sentence.
     *
     * <p>Shaped like {@link #FOLLOWUP_GAINS_QUOTED_EOT_AND_SELF_POWER_BOOST} above and split from
     * it for the same reason the sibling is split from the plain grants: what follows the "and"
     * decides which primitives run, and neither pattern can read the other's tail. The sentence
     * never breaks, because its only ". " sequences sit inside the quotations.
     *
     * <p>Groups {@code first} and {@code second} are the two quoted clauses, each checked by the
     * caller before either is applied.
     */
    static final Pattern FOLLOWUP_GAINS_TWO_QUOTED_EOT = Pattern.compile(
        "(?i)^Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+it\\s+gains\\s+" +
        "\"(?<first>[^\"]+)\"\\s+and\\s+\"(?<second>[^\"]+)\"[.!]?$");
    /**
     * The self-reference a granted clause uses for whatever received it — "This Forward", "This
     * Character", or a bare "It". Used to confirm that a quoted grant is talking about its new
     * carrier rather than naming some other card.
     */
    static final Pattern GRANTED_CLAUSE_SELF_SUBJECT = Pattern.compile(
        "(?i)^(?:this\\s+(?:Forward|Character|Backup|Monster)|it)$");
    /** "It cannot attack or block this turn." and nothing else — an action clause of its own. */
    static final Pattern TARGET_ACTION_CANNOT_ATTACK_OR_BLOCK = Pattern.compile(
        "(?i)^(?:it|they)\\s+cannot\\s+attack\\s+or\\s+block\\s+this\\s+turn[.!]?$"
    );
    /**
     * Matches "it/they cannot attack or block this turn", and the quoted-grant wording —
     * 17-044R Onion Knight and 17-096H Man in Black's {\\code It gains "This Forward cannot
     * attack or block." until the end of the turn.}
     *
     * <p>The quoted arm pins the duration to "the turn", so 20-072C Gigas's "until the end of
     * your opponent's turn" falls through to
     * {\\link #FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_PERSISTENT} as it must — this pattern is
     * checked first and would otherwise shorten that grant to one turn.
     */
    static final Pattern FOLLOWUP_CANNOT_ATTACK_OR_BLOCK = Pattern.compile(
        "(?i)(?:it|they)\\s+(?:" +
            "cannot\\s+attack\\s+or\\s+block\\s+this\\s+turn" +
            // Either delimiter: 28-064H Cactuar quotes the granted sentence with ', every other
            // printing of it with ". Nothing else distinguishes them.
            "|gains\\s+[\"']This\\s+(?:Forward|Character|Backup|Monster)\\s+cannot\\s+attack\\s+or\\s+block\\.[\"']\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn" +
        ")\\.?"
    );
    /**
     * The same one-turn grant said to a group — "it gains"/"they gain" — anchored end to end, for
     * {@code parseTargetAction} to apply to a target list that some enclosing clause has already
     * selected and gated. 21-092R Man in Black is the printing: "If your opponent doesn't pay
     * 《3》, they gain "This Forward cannot attack or block." until the end of the turn."
     *
     * <p>Kept apart from {@link #FOLLOWUP_CANNOT_ATTACK_OR_BLOCK} rather than adding "gain" to
     * it, and the note on {@link #FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_PERSISTENT} says why: that
     * pattern's two readers both scan the <em>whole</em> followup with {@code find()}, so a plural
     * verb there would let them lift this grant off the tail of Man in Black's sentence and apply
     * it whether or not the toll was paid. Anchored and reached only through
     * {@code parseTargetAction}, this one can only ever see an effect clause that has already
     * been cut away from its gate.
     */
    /**
     * "Deal it/them N damage." as a target action — the anchored form, for
     * {@code parseTargetAction} to apply to a list some enclosing clause has already selected.
     *
     * <p>Its absence there is why Hugo 24-064R dealt his 8000 with no toll: the pay-or-else gate
     * only claims a followup whose action {@code parseTargetAction} can read, so the gate
     * declined and a {@code find()} damage branch further down took the clause and ran it
     * unconditionally. Arkasodara 20-064C and Man in Black 21-092R were gated correctly the whole
     * time, because "break it" and the quoted grant are both in that vocabulary.
     *
     * <p>Anchored, unlike {@link #FOLLOWUP_DAMAGE}, and without its "deal it and X" arm: an
     * action handed to a target list is the whole clause or none of it.
     */
    static final Pattern TARGET_ACTION_DEAL_DAMAGE = Pattern.compile(
        "(?i)^deal\\s+(?:it|them)\\s+(?<amount>\\d+)\\s+damage[.!]?$"
    );
    static final Pattern FOLLOWUP_GAINS_QUOTED_CANNOT_ATTACK_OR_BLOCK = Pattern.compile(
        "(?i)^(?:it|they)\\s+gains?\\s+[\"']This\\s+(?:Forward|Character|Backup|Monster)\\s+" +
        "cannot\\s+attack\\s+or\\s+block\\.[\"']\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?$"
    );
    /**
     * Matches "During this turn, it cannot attack or block, and if it is dealt damage, the damage
     * becomes 0 instead." — 5-081C Cockatrice, the corpus's only printing that pairs the combat
     * lock with a damage shield.
     *
     * <p>Must be checked ahead of both {@link #FOLLOWUP_CANNOT_ATTACK_OR_BLOCK} and
     * {@link #FOLLOWUP_NEGATE_DAMAGE}, for the reason its Kitone sibling below gives: each of them
     * finds its own half inside this sentence and would drop the other.
     */
    static final Pattern FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_AND_NEGATE_DAMAGE = Pattern.compile(
        "(?i)^(?:During\\s+this\\s+turn[,.]?\\s+)?(?:it|they)\\s+cannot\\s+attack\\s+or\\s+block[,.]?\\s+" +
        "and\\s+if\\s+(?:it|they)\\s+(?:is|are)\\s+dealt\\s+damage,\\s+the\\s+damage\\s+becomes\\s+0\\s+instead[.!]?$"
    );
    /**
     * Matches "Dull it[ and Freeze it]. During this turn, if it &lt;is dealt damage | deals damage
     * to a Forward or a player&gt;, the damage becomes 0 instead." — 9-068H Mist Dragon's second
     * option, which shields what it dulls, and 23-024R Shiva, which blanks what it freezes.
     *
     * <p>Two sentences read as one, for the reason the Cockatrice pattern above gives: the dull
     * branches scan {@code primaryFollowup} with {@code find()} and would claim the first sentence
     * while the second fell to the secondary parser, where "it" names nothing.
     *
     * <p>Exactly one of {@code incoming} and {@code outgoing} is set, and they are opposite
     * directions of the same replacement — one shields the chosen card, the other disarms it.
     */
    static final Pattern FOLLOWUP_DULL_THEN_DAMAGE_SHIELD = Pattern.compile(
        "(?i)^Dulls?\\s+(?:it|them)(?:\\s+and\\s+Freeze\\s+(?:it|them))?[.!]\\s+" +
        "During\\s+this\\s+turn,\\s+if\\s+(?:it|they)\\s+" +
        "(?:(?<incoming>(?:is|are)\\s+dealt\\s+damage)" +
        "|(?<outgoing>deals?\\s+damage\\s+to\\s+a\\s+Forward\\s+or\\s+a\\s+player))," +
        "\\s+the\\s+damage\\s+becomes\\s+0\\s+instead[.!]?\\s*$"
    );
    /**
     * Matches the standalone outgoing-damage replacement "[During this turn,] if it deals
     * &lt;scope&gt;[ this turn], the damage becomes 0 instead." — the sentence on its own, where
     * {@link #FOLLOWUP_DULL_THEN_DAMAGE_SHIELD} wants a dull in front of it.
     *
     * <p>Two scopes, and they are not the same effect:
     * <ul>
     *   <li>{@code any} — "damage to a Forward or a player" (23-024R Shiva) and "damage to you or
     *       a Forward" (24-056C Cu Sith). Two spellings of every way the card can deal damage;
     *       "you" is the caster, and the only player a chosen Forward deals damage to.</li>
     *   <li>{@code nonbattle} — "damage other than battle damage to a Forward" (17-027R Shiva),
     *       which leaves combat damage and damage to a player alone.</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_OUTGOING_DMG_ZERO_THIS_TURN = Pattern.compile(
        "(?i)^(?:During\\s+this\\s+turn,\\s+)?If\\s+(?:it|they)\\s+deals?\\s+" +
        "(?:(?<nonbattle>damage\\s+other\\s+than\\s+battle\\s+damage\\s+to\\s+a\\s+Forward)" +
        "|(?<any>damage\\s+to\\s+(?:a\\s+Forward\\s+or\\s+a\\s+player|you\\s+or\\s+a\\s+Forward)))" +
        "(?:\\s+this\\s+turn)?,\\s+the\\s+damage\\s+becomes\\s+0\\s+instead[.!]?\\s*$"
    );
    /**
     * The incoming twin of {@link #FOLLOWUP_OUTGOING_DMG_ZERO_THIS_TURN}: "During this turn, if it
     * is dealt damage[ by abilities], the damage becomes 0 instead." printed on its own, where
     * {@link #FOLLOWUP_DULL_THEN_DAMAGE_SHIELD} wants a dull in front of it.
     *
     * <p>Two scopes. Bare (30-057H Kimahri), every damage the chosen card is dealt for the rest of
     * the turn. With {@code abilities} (30-091C White Mage), only damage from abilities, either
     * player's: Summons and battle damage go through. Anchored end to end, so 5-136C Flintlock's
     * "dealt damage less than its power" and 5-081C Cockatrice's attack-and-block lock in front are
     * left to their own readers.
     */
    static final Pattern FOLLOWUP_INCOMING_DMG_ZERO_THIS_TURN = Pattern.compile(
        "(?i)^During\\s+this\\s+turn,\\s+if\\s+(?:it|they)\\s+(?:is|are)\\s+dealt\\s+damage" +
        "(?<abilities>\\s+by\\s+abilities)?,\\s+the\\s+damage\\s+becomes\\s+0\\s+instead[.!]?\\s*$"
    );
    /**
     * Matches "Return it to its owner's hand. Until the end of the next turn, your opponent cannot
     * cast any copies of it." — 19-101R Leviathan, the corpus's only printing of a cast ban that
     * outlives the turn it is set in.
     *
     * <p>Read as one clause because "it" in the second sentence names the card the first has
     * already put in hand: split, the ban is left to the secondary parser with no referent, and
     * the bounce runs alone.
     */
    static final Pattern FOLLOWUP_RETURN_TO_HAND_THEN_BAN_COPIES = Pattern.compile(
        "(?i)^Return\\s+(?:it|them)\\s+to\\s+(?:its|their)\\s+owner'?s?'?\\s+hands?[.!]\\s+" +
        "Until\\s+the\\s+end\\s+of\\s+the\\s+next\\s+turn,\\s+your\\s+opponent\\s+cannot\\s+cast\\s+" +
        "any\\s+copies\\s+of\\s+(?:it|them)[.!]?\\s*$"
    );
    /**
     * Matches "Remove it from the game. As long as [card] is on the field, your opponent cannot play
     * any copies of the removed card." — 16-026L Cloud of Darkness. One clause for the reason its
     * neighbour above is: the ban names the card the first sentence has already taken away.
     */
    static final Pattern FOLLOWUP_RFG_THEN_BAN_COPIES_WHILE_ON_FIELD = Pattern.compile(
        "(?i)^Remove\\s+it\\s+from\\s+the\\s+game[.!]\\s+As\\s+long\\s+as\\s+(?<card>[^,]+?)\\s+is\\s+on\\s+the\\s+field,\\s+" +
        "your\\s+opponent\\s+cannot\\s+play\\s+any\\s+copies\\s+of\\s+the\\s+removed\\s+card[.!]?\\s*$"
    );
    /**
     * Matches "Return it to its owner's hand. [If you do so,|Then,] you may play 1 &lt;type&gt;
     * [that costs N CP more/less than it|of the same cost as it] from your hand onto the field."
     * — 12-083C Ninja and 12-098H Strago, the corpus's only two printings.
     *
     * <p>Read as one clause for the reason {@link #FOLLOWUP_RETURN_TO_HAND_THEN_BAN_COPIES} is: the
     * second sentence's "it" names the card the first sentence has already put in hand. Here it is
     * worse than a missing referent — the cost being asked for is that card's, so split, the play
     * has no price at all and the whole second sentence was being dropped.
     *
     * <ul>
     *   <li>{@code ifdoso} — non-null for Ninja's conditional wording; Strago's "Then," sequences
     *       rather than conditions, and the play happens either way.</li>
     *   <li>{@code delta} / {@code dir} — the offset from the returned card's cost. Both null for
     *       the "same cost" wording, which is the offset zero.</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_RETURN_TO_HAND_THEN_PLAY_RELATIVE_COST = Pattern.compile(
        "(?i)^Return\\s+it\\s+to\\s+its\\s+owner'?s?'?\\s+hand[.!]\\s+" +
        "(?:(?<ifdoso>If\\s+you\\s+do\\s+so,)|Then,)\\s+you\\s+may\\s+play\\s+1\\s+" +
        "(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+" +
        "(?:that\\s+costs\\s+(?<delta>\\d+)\\s+CP\\s+(?<dir>more|less)\\s+than\\s+it" +
            "|of\\s+the\\s+same\\s+cost\\s+as\\s+it)\\s+" +
        "from\\s+your\\s+hand\\s+onto\\s+(?:the\\s+)?field[.!]?\\s*$"
    );
    /**
     * Matches "Halve its power until the end of the turn (round down to the nearest 1000)." —
     * 5-133H Bismarck's third option, and the corpus's only printing of "halve".
     *
     * <p>The rounding note is part of the arithmetic, not a reminder, so it is required rather
     * than optional: a printing that halved without saying which way to round would be a
     * different effect and should not quietly borrow this one's answer.
     */
    static final Pattern FOLLOWUP_HALVE_POWER = Pattern.compile(
        "(?i)^Halve\\s+(?:its|their)\\s+power\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s+" +
        "\\(\\s*round\\s+down\\s+to\\s+the\\s+nearest\\s+1000\\s*\\)[.!]?\\s*$"
    );
    /**
     * Matches "During this turn, it cannot attack or block, and it cannot use action abilities."
     * — 14-064R Kitone.  Three restrictions in one sentence, and the only wording in the corpus
     * that shuts a single chosen Character out of action abilities (14-045H Sin's lock is a
     * field-wide auto-ability, not a chosen target).
     *
     * <p>Must be checked ahead of {@link #FOLLOWUP_CANNOT_ATTACK_OR_BLOCK}: that pattern currently
     * requires a trailing "this turn" and so does not claim this text, but both scan with
     * {@code find()}, and any future widening of it would take the first clause here and silently
     * drop the action-ability half.
     */
    static final Pattern FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_AND_NO_ACTION_ABILITIES = Pattern.compile(
        "(?i)(?:During\\s+this\\s+turn[,.]?\\s+)?(?:it|they)\\s+cannot\\s+attack\\s+or\\s+block[,.]?\\s+" +
        "and\\s+(?:it|they)\\s+cannot\\s+use\\s+action\\s+abilities[.!]?"
    );
    /**
     * Matches "it cannot attack or block until the end of your opponent's turn" or
     * "…until the end of the next turn".
     *
     * <p>The quoted arm takes "gain" as well as "gains", because the plural subject takes the
     * plural verb: 20-072C Gigas (FFCC) chooses one Forward and says "It gains …", 29-070R Dragon
     * Zombie chooses up to three and says "They gain …". The verb is the only difference between
     * the two texts.
     *
     * <p>Only the persistent member of the family takes "gain" — the one-turn
     * {@link #FOLLOWUP_CANNOT_ATTACK_OR_BLOCK} deliberately does not. Its one "They gain" text
     * (21-092R Man in Black) puts the grant behind "If your opponent doesn't pay 《3》", which no
     * followup branch reads; widening that pattern would claim the grant off the tail of the
     * sentence under {@code find()} and apply it whether or not the toll was paid.
     */
    static final Pattern FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_PERSISTENT = Pattern.compile(
        "(?i)(?:it|they)\\s+(?:" +
            "cannot\\s+attack\\s+or\\s+block\\s+until\\s+the\\s+end\\s+of\\s+" +
                "(?:your\\s+opponent's|the\\s+next)\\s+turn" +
            "|gains?\\s+\"This\\s+(?:Forward|Character|Backup|Monster)\\s+cannot\\s+attack\\s+or\\s+block\\.\"\\s+until\\s+the\\s+end\\s+of\\s+" +
                "(?:your\\s+opponent's|the\\s+next)\\s+turn" +
        ")\\.?"
    );
    /**
     * Standalone "[CardName] cannot attack or block." — permanent self-restriction.
     * {@code cardname} captures the subject name.
     */
    static final Pattern STANDALONE_CANNOT_ATTACK_OR_BLOCK = Pattern.compile(
        "(?i)^(?<cardname>.+?)\\s+cannot\\s+attack\\s+or\\s+block[.!]?\\s*$"
    );
    /**
     * Standalone "[CardName] cannot attack." — permanent attack-only restriction.
     * {@code cardname} captures the subject name.
     */
    static final Pattern STANDALONE_CANNOT_ATTACK = Pattern.compile(
        "(?i)^(?<cardname>.+?)\\s+cannot\\s+attack[.!]?\\s*$"
    );
    /**
     * "If you don't control a Card Name [X] Forward, [CardName] cannot attack or block."
     * {@code required} — the card name that must be controlled; {@code subject} — the card restricted.
     */
    static final Pattern IF_DONT_CONTROL_CARD_NAME_FWD_CANNOT_ATTACK_OR_BLOCK = Pattern.compile(
        "(?i)If\\s+you\\s+don(?:'t|not)\\s+control\\s+(?:a\\s+)?Card\\s+Name\\s+(?<required>\\S+(?:\\s+\\S+)*)\\s+Forward,?\\s+" +
        "(?<subject>\\S+(?:\\s+\\S+)*)\\s+cannot\\s+attack\\s+or\\s+block[.!]?\\s*$"
    );
    /**
     * "If [N] or less [CounterName] Counter(s) are placed on [CardName], [CardName] cannot attack or block."
     * {@code count} — the counter threshold; {@code countername} — counter type; {@code target} — the card checked;
     * {@code subject} — the card restricted.
     */
    static final Pattern IF_COUNTER_LIMIT_CANNOT_ATTACK_OR_BLOCK = Pattern.compile(
        "(?i)If\\s+(?<count>\\d+)\\s+or\\s+less\\s+(?<countername>\\S+)\\s+Counters?\\s+are\\s+placed\\s+on\\s+" +
        "(?<target>\\S+(?:\\s+\\S+)*),?\\s+(?<subject>\\S+(?:\\s+\\S+)*)\\s+cannot\\s+attack\\s+or\\s+block[.!]?\\s*$"
    );
    /**
     * "If your opponent doesn't control [any] Forwards, [CardName] cannot attack."
     * {@code subject} — the card that cannot attack.
     */
    static final Pattern IF_OPP_NO_FORWARDS_CANNOT_ATTACK = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+(?:doesn'?t|does\\s+not)\\s+control\\s+(?:any\\s+)?Forwards?," +
        "\\s+(?<subject>.+?)\\s+cannot\\s+attack[.!]?\\s*$"
    );

    // =========================================================================================
    // Turn-phase and delayed triggers
    // =========================================================================================
    /**
     * Matches "At the end of this turn, if you control &lt;cardName&gt;, deal it N damage."
     * Used as a Choose followup that queues conditional damage to fire at the end phase.
     * <ul>
     *   <li>Group {@code cardName} — the card the ability user must control</li>
     *   <li>Group {@code damage}   — fixed damage amount</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_END_OF_TURN_COND_DAMAGE = Pattern.compile(
        "(?i)At\\s+the\\s+end\\s+of\\s+this\\s+turn,\\s+if\\s+you\\s+control\\s+(?<cardName>.+?),\\s+deal\\s+it\\s+(?<damage>\\d+)\\s+damage\\.?"
    );
    /** Matches "At the end of this turn, &lt;rest&gt;" — any delayed standalone effect. */
    static final Pattern AT_END_OF_TURN_PATTERN = Pattern.compile(
        "(?i)At\\s+the\\s+end\\s+of\\s+this\\s+turn,\\s+(?<rest>.+)"
    );
    /** Matches "At the end of the turn, break [CardName]." — a self-break rider on "becomes a Forward" abilities. */
    static final Pattern AT_END_OF_TURN_BREAK_SOURCE = Pattern.compile(
        "(?i)At\\s+the\\s+end\\s+of\\s+(?:the|this)\\s+turn,\\s+break\\s+.+?[.!]?"
    );
    /**
     * Shared boundary lookahead for the "global" (card-less) phase-trigger patterns' {@code inner}
     * capture group below — stops before the next "[[br]]" marker, the next "When ..." trigger
     * sentence, or a cost-token action-ability header (or end of string). Mirrors the boundary
     * already used by {@code CardData.AUTO_ABILITY_PATTERN} and {@code CardData.WARP_COUNTER_PATTERN}
     * so a multi-ability card text (e.g. "At the beginning of your Main Phase 1, X.[[br]]   When Y,
     * Z.") doesn't have its first inner effect swallow the second ability's text too.
     */
    static final String GLOBAL_TRIGGER_INNER_BOUNDARY =
        "(?=\\s*\\[\\[br\\]\\]|\\s*When\\s+[^,]+?\\s+(?:forms?\\s+a\\s+party\\s+and\\s+attacks?" +
        "|attacks?|blocks?|enters?|leaves?|is\\s+(?:put|removed|blocked)|deals?|uses?|becomes?)" +
        "|\\s*(?:《[^》]+》)+\\s*:|\\s*$)";
    /**
     * Matches "At the end of [each of your turns | your turn], &lt;inner&gt;" — both wordings name the
     * same trigger, the controller's own end phase. The shorter form appears on Libroarian 8-084R,
     * Death Machine 8-102R and Rem 9-059R, and inside Vayne 9-022L's granted ability (which callers
     * must skip, since text quoted on a card is not that card's own ability).
     */
    static final Pattern AT_END_OF_EACH_TURN_PATTERN = Pattern.compile(
        "(?i)At\\s+the\\s+end\\s+of\\s+(?:each\\s+of\\s+your\\s+turns?|your\\s+turn)\\s*,\\s+" +
        "(?<inner>.+?)\\s*" + GLOBAL_TRIGGER_INNER_BOUNDARY,
        Pattern.DOTALL
    );
    /** Matches "At the end of each player's turn, &lt;inner&gt;" — fires at both players' end phase. */
    static final Pattern AT_END_OF_EACH_PLAYERS_TURN_PATTERN = Pattern.compile(
        "(?i)At\\s+the\\s+end\\s+of\\s+each\\s+player'?s\\s+turn,\\s+" +
        "(?<inner>.+?)\\s*" + GLOBAL_TRIGGER_INNER_BOUNDARY,
        Pattern.DOTALL
    );
    /**
     * "At the end of the turn, &lt;inner&gt;" as a line of its own: the end of every turn the card is on
     * the field for, either player's (5-116H Lightning). Inside another ability the same words put off
     * what that ability does ("Play it onto the field at the end of the turn"), so only a line that
     * opens with them is this trigger.
     */
    static final Pattern AT_END_OF_THE_TURN_LINE_PATTERN = Pattern.compile(
        "(?i)(?:^|\\[\\[br\\]\\])\\s*At\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+" +
        "(?<inner>.+?)\\s*" + GLOBAL_TRIGGER_INNER_BOUNDARY,
        Pattern.DOTALL
    );
    /**
     * "If there are N or more cards removed from the game, &lt;effect&gt;"
     * Group {@code count} is the threshold; {@code inner} is the conditional effect text.
     */
    static final Pattern IF_RFP_COUNT_INNER = Pattern.compile(
        "(?i)^If\\s+there\\s+are\\s+(?<count>\\d+)\\s+or\\s+more\\s+cards?\\s+removed\\s+from\\s+the\\s+game,\\s+(?<inner>.+)",
        Pattern.DOTALL
    );
    /**
     * The owner-scoped counterpart of {@link #IF_RFP_COUNT_INNER}: "If N or more of <b>your</b>
     * cards have been removed from the game, &lt;effect&gt;" and its relatives.
     *
     * <p>Disjoint from that pattern, which needs a literal "there are" and counts both players'
     * RFP zones. This one counts only the cards the ability user owns, and covers the three
     * printed wordings:
     * <ul>
     *   <li>"If 1 or more of your cards have been removed from the game, …" (20-107H Urianger)</li>
     *   <li>"If you have 2 or more Job Remnant you own removed from the game, …" (28-022L)</li>
     *   <li>"If any Job Eikon you own are removed from the game, …" (29-053R)</li>
     * </ul>
     * Groups: {@code count} — the threshold, absent when {@code any} is set (which means 1);
     * {@code job} — an optional Job restriction; {@code inner} — the gated effect.
     */
    static final String SELF_RFG_CONDITION =
        "(?:you\\s+have\\s+)?" +
        "(?:(?<count>\\d+)\\s+or\\s+more|(?<any>any))\\s+" +
        "(?:of\\s+your\\s+)?" +
        "(?:Job\\s+(?<job>[^,]+?)|cards?)\\s+" +
        "(?:you\\s+own\\s+)?" +
        "(?:have\\s+been\\s+|are\\s+|is\\s+)?removed\\s+from\\s+the\\s+game";
    static final Pattern IF_SELF_RFG_COUNT_INNER = Pattern.compile(
        "(?i)^If\\s+" + SELF_RFG_CONDITION + ",\\s+(?<inner>.+)",
        Pattern.DOTALL
    );
    /**
     * The condition of {@link #IF_SELF_RFG_COUNT_INNER} on its own, without "If" or the comma, for
     * the choose chain's state gate: 24-050C Bartz's "choose up to 2 Backups. If any cards you own
     * are removed from the game, activate them." Same groups, less {@code inner}.
     */
    static final Pattern SELF_RFG_CONDITION_WHOLE = Pattern.compile(
        "(?i)^" + SELF_RFG_CONDITION + "$"
    );

    /**
     * The subject of a "put from the field into the Break Zone this turn" gate, without the
     * leading "If" or the trailing comma — shared by the two gate patterns below so the leading
     * and the "instead" forms cannot drift apart.
     *
     * <p>Groups: {@code count} — the threshold, absent when the text says "a"/"an" (which means
     * 1); {@code type} — the card type asked about; {@code scope} — "you" or "opponent", absent
     * when the printed text names no controller at all (15-100R Ragelise).
     */
    private static final String PUT_FROM_FIELD_TO_BZ_GATE_SUBJECT =
        "(?:(?<count>\\d+)\\s+or\\s+more|an?)\\s+" +
        "(?<type>Forwards?|Characters?|Backups?|Monsters?)\\s+" +
        "(?:(?<scope>you|opponent)\\s+controlled\\s+)?" +
        "(?:has\\s+been\\s+|have\\s+been\\s+|was\\s+|were\\s+|is\\s+|are\\s+)?" +
        "put\\s+from\\s+the\\s+field\\s+into\\s+the\\s+Break\\s+Zone\\s+this\\s+turn";

    /**
     * Matches a leading "If &lt;subject&gt; put from the field into the Break Zone this turn,
     * &lt;effect&gt;" gate, where the subject is {@link #PUT_FROM_FIELD_TO_BZ_GATE_SUBJECT}:
     * <ul>
     *   <li>"if 2 or more Forwards opponent controlled were put … , your opponent discards 1 card."
     *       (24-024R Shiva (XVI))</li>
     *   <li>"if a Forward you controlled has been put … , gain 《C》." (15-035H Setzer)</li>
     *   <li>"if a Forward has been put … , gain 《C》." (15-100R Ragelise)</li>
     * </ul>
     * Group {@code inner} is the gated effect, dispatched back through {@link ActionResolver#parse}.
     */
    static final Pattern IF_PUT_FROM_FIELD_TO_BZ_THIS_TURN_INNER = Pattern.compile(
        "(?i)^If\\s+" + PUT_FROM_FIELD_TO_BZ_GATE_SUBJECT + ",\\s+(?<inner>.+)",
        Pattern.DOTALL
    );

    /**
     * Matches "If your opponent has received N points of damage or less, &lt;effect&gt;" —
     * 29-013H Bahamut's delayed payoff — and its self-facing twin "If you have received N points
     * of damage or less, &lt;effect&gt;" (16-020L Luso, 18-078R Cindy). Group {@code who} is
     * {@code "your opponent has"} or {@code "you have"}.
     *
     * <p>The "or more" twin of this condition is read elsewhere, by
     * {@code DamageInsteadCondition}, which serves one specific family and is not a gate over an
     * arbitrary effect. This is: without it the gated tail was claimed by the effect parsers with
     * find() and Bahamut pinged the opponent whatever their damage count, Cindy dealt her
     * controller damage however much they had already taken, and Luso's tail was misread outright.
     */
    static final Pattern IF_DAMAGE_AT_MOST_INNER = Pattern.compile(
        "(?i)^If\\s+(?<who>your\\s+opponent\\s+has|you\\s+have)\\s+received\\s+(?<count>\\d+)\\s+" +
        "points?\\s+of\\s+damage\\s+or\\s+less,\\s+(?<inner>.+)",
        Pattern.DOTALL
    );
    /**
     * The "or more" twin of {@link #IF_DAMAGE_AT_MOST_INNER} as a gate over an arbitrary effect —
     * 13-100R Leviathan's "If you have received 5 points of damage or more, all the Forwards you
     * control also gain …". Dispatched last, so it reads only what no other parser claims; an
     * "… instead" upgrade is {@code DamageInsteadCondition}'s and is declined by the parser.
     */
    static final Pattern IF_DAMAGE_AT_LEAST_INNER = Pattern.compile(
        "(?i)^If\\s+(?<who>your\\s+opponent\\s+has|you\\s+have)\\s+received\\s+(?<count>\\d+)\\s+" +
        "points?\\s+of\\s+damage\\s+or\\s+more,\\s+(?<inner>.+)",
        Pattern.DOTALL
    );

    /**
     * Matches the replacement form of the same gate — a plain effect, then the gate, then what
     * happens "instead": "Place 1 Knowledge Counter on Ghido. If a Character you controlled has
     * been put from the field into the Break Zone this turn, place 3 Knowledge Counters on Ghido
     * instead." (22-060H Ghido, the only printing).
     *
     * <p>Groups {@code base} and {@code alt} are the two effects, each dispatched back through
     * {@link ActionResolver#parse}; the gate's own groups are as above.
     */
    static final Pattern PUT_FROM_FIELD_TO_BZ_THIS_TURN_INSTEAD = Pattern.compile(
        "(?i)^(?<base>.+?)[.!]\\s+If\\s+" + PUT_FROM_FIELD_TO_BZ_GATE_SUBJECT +
        ",\\s+(?<alt>.+?)\\s+instead[.!]?\\s*$",
        Pattern.DOTALL
    );

    /**
     * Matches the mid-sentence form of the same gate — a lead clause that sets a target, then the
     * gate, then what is done to it: "choose 1 Forward opponent controls. If a Forward you
     * controlled has been put from the field into the Break Zone this turn, deal it 9000 damage."
     * (16-021C Rain, the only printing).
     *
     * <p>Groups {@code lead} and {@code tail} are rejoined and dispatched as one effect, because
     * the tail's "it" refers to what the lead chose and only the combined sentence carries that
     * link. Distinguished from {@link #PUT_FROM_FIELD_TO_BZ_THIS_TURN_INSTEAD} by the absence of
     * a trailing "instead", and that one is tried first so it cannot be claimed here.
     */
    static final Pattern PUT_FROM_FIELD_TO_BZ_THIS_TURN_MIDGATE = Pattern.compile(
        "(?i)^(?<lead>.+?[.!])\\s+If\\s+" + PUT_FROM_FIELD_TO_BZ_GATE_SUBJECT +
        ",\\s+(?<tail>.+)$",
        Pattern.DOTALL
    );

    /**
     * Matches "&lt;effect&gt; or put &lt;Self&gt; into the Break Zone" — an upkeep the card's
     * controller either meets or loses the card for: "remove 3 cards from your Break Zone from
     * the game or put Sephiroth into the Break Zone" (11-138S Sephiroth, the only printing).
     *
     * <p>Group {@code alt} is the effect offered as the alternative and is dispatched back
     * through {@link ActionResolver#parse}; {@code name} must be the source card's own name,
     * which is what makes this an upkeep rather than an ordinary either-or.
     *
     * <p>The non-greedy {@code alt} takes the earliest "or" that still lets the tail match, and
     * the tail is anchored to the end, so an alternative containing its own "or" ("8000 power or
     * less") is not cut short.
     */
    static final Pattern EFFECT_OR_PUT_SELF_TO_BZ = Pattern.compile(
        "(?i)^(?<alt>.+?)\\s+or\\s+put\\s+(?<name>[^,.]+?)\\s+into\\s+the\\s+Break\\s+Zone[.!]?\\s*$",
        Pattern.DOTALL
    );
    /**
     * "At the beginning of your Main Phase 1[ each turn etc.], &lt;effect&gt;"
     * Group {@code inner} captures the effect text after the trigger comma.  Modeled on
     * {@link #AT_END_OF_EACH_TURN_PATTERN} — the inner effect is dispatched through
     * the full {@link #parse} chain so any supported effect can follow the trigger.
     */
    static final Pattern AT_BEGINNING_OF_MAIN_PHASE_1_PATTERN = Pattern.compile(
        "(?i)At\\s+the\\s+beginning\\s+of\\s+your\\s+Main\\s+Phase\\s+1\\b[^,]*,\\s+" +
        "(?<inner>.+?)\\s*" + GLOBAL_TRIGGER_INNER_BOUNDARY,
        Pattern.DOTALL
    );
    /** Same as {@link #AT_BEGINNING_OF_MAIN_PHASE_1_PATTERN} but for Main Phase 2. */
    static final Pattern AT_BEGINNING_OF_MAIN_PHASE_2_PATTERN = Pattern.compile(
        "(?i)At\\s+the\\s+beginning\\s+of\\s+your\\s+Main\\s+Phase\\s+2\\b[^,]*,\\s+" +
        "(?<inner>.+?)\\s*" + GLOBAL_TRIGGER_INNER_BOUNDARY,
        Pattern.DOTALL
    );
    /**
     * "At the beginning of Main Phase [1|2] during each of your turns, &lt;effect&gt;" — the other
     * spelling of {@link #AT_BEGINNING_OF_MAIN_PHASE_1_PATTERN} and its Main Phase 2 twin, and by
     * far the commoner one: ten printings say it this way against five for "your Main Phase 1".
     * Groups: {@code phase} — 1 or 2; {@code inner} — the effect after the trigger comma.
     *
     * <p>One pattern for both phases because the two wordings differ only in that digit, where the
     * "your Main Phase N" pair are separate constants only because they were written separately.
     *
     * <p>Deliberately not folded into those by making "your " optional: this wording is also the
     * tail of "When [X] enters the field or at the beginning of Main Phase 1 during each of your
     * turns" ({@link #ETF_OR_PHASE_TRIGGER_PATTERN}), whose pass registers both triggers and strips
     * its region first. A pass reading this constant must therefore run after that one — which the
     * Main Phase passes already do.
     */
    static final Pattern AT_BEGINNING_OF_MAIN_PHASE_EACH_YOUR_TURN_PATTERN = Pattern.compile(
        "(?i)At\\s+the\\s+beginning\\s+of\\s+Main\\s+Phase\\s+(?<phase>[12])\\s+" +
        "during\\s+each\\s+of\\s+your\\s+turns,\\s+" +
        "(?<inner>.+?)\\s*" + GLOBAL_TRIGGER_INNER_BOUNDARY,
        Pattern.DOTALL
    );
    /**
     * "At the beginning of Main Phase 1 during each player's turn, &lt;effect&gt;" — Ardyn 28-002R,
     * the both-turns twin of {@link #AT_BEGINNING_OF_MAIN_PHASE_EACH_YOUR_TURN_PATTERN} and the
     * other spelling of {@link #AT_BEGINNING_OF_MAIN_PHASE_1_EACH_TURN_PATTERN}'s "Each turn, at
     * the beginning of Main Phase 1".
     *
     * <p>Main Phase 1 only: no printing says it of Main Phase 2, and the trigger key it feeds
     * exists for the first Main Phase alone. Group {@code inner} — the effect after the comma.
     */
    static final Pattern AT_BEGINNING_OF_MAIN_PHASE_1_EACH_PLAYERS_TURN_PATTERN = Pattern.compile(
        "(?i)At\\s+the\\s+beginning\\s+of\\s+Main\\s+Phase\\s+1\\s+" +
        "during\\s+each\\s+player'?s\\s+turns?,\\s+" +
        "(?<inner>.+?)\\s*" + GLOBAL_TRIGGER_INNER_BOUNDARY,
        Pattern.DOTALL
    );
    /**
     * "Each turn, at the beginning of Main Phase 1, [inner]" — fires at BOTH players' Main Phase 1 starts.
     * Group {@code inner} — the conditional effect to evaluate.
     */
    static final Pattern AT_BEGINNING_OF_MAIN_PHASE_1_EACH_TURN_PATTERN = Pattern.compile(
        "(?i)Each\\s+turn,?\\s+at\\s+the\\s+beginning\\s+of\\s+Main\\s+Phase\\s+1,\\s+" +
        "(?<inner>.+?)\\s*" + GLOBAL_TRIGGER_INNER_BOUNDARY,
        Pattern.DOTALL
    );
    /**
     * "At the beginning of your opponent's Main Phase 1, [inner]" — fires at the start of the
     * opponent's Main Phase 1 (i.e., when the card controller's opponent begins their Main Phase 1).
     * Group {@code inner} — the effect to evaluate.
     */
    static final Pattern AT_BEGINNING_OF_OPP_MAIN_PHASE_1_PATTERN = Pattern.compile(
        "(?i)At\\s+the\\s+beginning\\s+of\\s+your\\s+opponent'?s\\s+Main\\s+Phase\\s+1\\b[^,]*,\\s+" +
        "(?<inner>.+?)\\s*" + GLOBAL_TRIGGER_INNER_BOUNDARY,
        Pattern.DOTALL
    );
    /**
     * "At the end of your opponent's turn, [inner]" — fires at the end of the controlling player's
     * opponent's turn (i.e., whenever the opponent ends their turn).
     * Group {@code inner} — the effect to fire.
     */
    /**
     * Matches a leading "At the end of your opponent's turn, [effect]" on an effect that is being
     * resolved <em>now</em> by some other trigger — 20-057L The Goddess's "When The Goddess enters
     * the field, at the end of your opponent's turn, break …".  Group {@code inner} is the effect
     * to defer.
     *
     * <p>Distinct from {@link #AT_END_OF_OPP_TURN_PATTERN}, which describes an ability whose
     * <em>own</em> trigger is the end of the opponent's turn and whose caller therefore already
     * runs it at the right moment.  This one is a one-shot delay set up by a different trigger, so
     * the inner effect has to be queued rather than run.
     */
    static final Pattern AT_END_OF_OPP_TURN_DELAY_PREFIX = Pattern.compile(
        "(?i)^\\s*(?:and\\s+)?at\\s+the\\s+end\\s+of\\s+your\\s+opponent'?s\\s+turn,\\s*(?<inner>\\S.*)$",
        Pattern.DOTALL
    );
    /**
     * Matches an action whose only target is a bare pronoun — "break it", "return them".  Such a
     * clause cannot stand alone: whatever it refers to was named by the sentence before it.
     * Mirrors the identically-shaped guard in {@code CardData}, which decides whether a delayed
     * clause may be lifted into an ability of its own.
     */
    static final Pattern DELAYED_BARE_PRONOUN_ACTION = Pattern.compile(
        "(?i)^\\w+\\s+(?:it|them)\\b"
    );
    /**
     * Matches "Place N [Name] Counter(s) on all [the] Forwards [opponent controls|you control]."
     * (20-057L The Goddess.)  The singular "on it" form is a choose followup and lives in
     * {@link #FOLLOWUP_PLACE_COUNTER_ON_IT}.
     */
    static final Pattern PLACE_COUNTER_ON_ALL_FORWARDS = Pattern.compile(
        "(?i)^\\s*place\\s+(?<count>\\d+)\\s+(?<name>[A-Za-z][A-Za-z ]*?)\\s+Counters?\\s+on\\s+" +
        "all\\s+(?:the\\s+)?Forwards?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?[.!]?\\s*$"
    );
    static final Pattern AT_END_OF_OPP_TURN_PATTERN = Pattern.compile(
        "(?i)At\\s+the\\s+end\\s+of\\s+(?:each\\s+of\\s+)?your\\s+opponent'?s\\s+turns?,\\s+" +
        "(?<inner>.+?)\\s*" + GLOBAL_TRIGGER_INNER_BOUNDARY,
        Pattern.DOTALL
    );

    // =========================================================================================
    // Naming an element, job or category
    // =========================================================================================
    /**
     * "(Select|Name) 1 Element. &lt;CardName&gt; becomes that Element[ (this effect does not end at
     * the end of the turn)]." Group {@code name} is the card whose element changes; the
     * trailing parenthetical, when present, marks this as a permanent override.  Used by
     * {@link #tryParseElementChange}, which also checks {@code source.name()} matches
     * {@code name} so this parser cannot fire on an unrelated card.
     *
     * <p>Both printings of the effect are one rule with two house styles, and the pattern spans
     * the difference rather than being copied per style: Kam'lanaut 5-148H writes "select", puts
     * the parenthetical inside the sentence and its period outside; Princess Sarah 11-128H writes
     * "name", closes the sentence first and puts the period inside the parentheses. Neither
     * variation says anything about what the effect does, so neither gets its own parser.
     */
    static final Pattern ELEMENT_CHANGE_PATTERN = Pattern.compile(
        "(?i)^\\s*(?:select|name)\\s+1\\s+Element\\.\\s+" +
        "(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+becomes\\s+that\\s+Element" +
        "(?:\\s*\\.?\\s*\\(this\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\))?" +
        "\\s*\\.?\\s*$"
    );
    /**
     * Matches "The [optional filter] Forwards you control can form a party with [anything]
     * Forwards of any Element this turn." — turn-scoped party-element-wildcard grant.
     * Identical to the field-ability form in {@link CardData#FIELD_PARTY_ANY_ELEMENT_PATTERN}
     * except it requires "this turn" at the end.
     */
    static final Pattern GRANT_PARTY_ANY_ELEMENT_THIS_TURN = Pattern.compile(
        "(?i)The\\s+" +
        "(?:Job\\s+(?<job>.+?)\\s+|Category\\s+(?<category>\\S+)\\s+|Card\\s+Name\\s+(?<cardname>\\S+)\\s+)?" +
        "Forwards?\\s+you\\s+control\\s+can\\s+form\\s+a\\s+party\\s+with\\s+" +
        "(?:.+?\\s+)?Forwards?\\s+of\\s+any\\s+Element\\s+this\\s+turn\\s*\\.?"
    );
    /**
     * Matches "Name 1 Element[ other than X[ or Y]]. [CardName] becomes the named Element until the end of the turn."
     * — element-only self-becomes with optional exclusion.
     */
    static final Pattern NAME_ELEMENT_ONLY_SELF_BECOMES = Pattern.compile(
        "(?i)Name\\s+1\\s+Element" +
        "(?:\\s+other\\s+than\\s+(?<exclude>[^.]+))?" +
        "[.!]?\\s+" +
        "(?<name>.+?)\\s+becomes?\\s+the\\s+named\\s+Element" +
        "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?"
    );
    /**
     * Matches "Name 1 Element and 1 Job" / "Name 1 Job and 1 Element" with an optional
     * "other than X[ or Y]" element exclusion, where the source card becomes the named Element
     * and Job until end of turn.
     */
    static final Pattern NAME_ELEMENT_AND_JOB_SELF_BECOMES = Pattern.compile(
        "(?i)Name\\s+1\\s+(?:Element\\s+and\\s+1\\s+Job|Job\\s+and\\s+1\\s+Element)" +
        "(?:\\s+other\\s+than\\s+(?<exclude>[^.]+))?" +
        "[.!]?\\s+" +
        "(?<name>.+?)\\s+becomes?\\s+the\\s+named\\s+(?:Element\\s+and\\s+Job|Job\\s+and\\s+Element)" +
        "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?"
    );
    /**
     * Matches "Name 1 Job and 1 Element[ other than X[ or Y]]. &lt;CardName&gt; gains named Job and
     * Element. [(This effect does not end at the end of the turn.)]" — a permanent element and job
     * grant (no EOT revert).
     */
    static final Pattern NAME_JOB_AND_ELEMENT_SELF_GAINS_PERMANENT = Pattern.compile(
        "(?i)Name\\s+1\\s+(?:Job\\s+and\\s+1\\s+Element|Element\\s+and\\s+1\\s+Job)" +
        "(?:\\s+other\\s+than\\s+(?<exclude>[^.]+))?" +
        "[.!]?\\s+" +
        "(?<name>.+?)\\s+gains?\\s+(?:the\\s+)?named\\s+(?:Job\\s+and\\s+Element|Element\\s+and\\s+Job)[.!]?\\s*" +
        "(?:\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\))?"
    );
    /**
     * Matches "Name 1 Job or 1 Element. Until the end of the turn, all Forwards you control
     * gain +N power and the named Job or Element."
     */
    static final Pattern NAME_JOB_OR_ELEMENT_ALL_FORWARDS_BOOST = Pattern.compile(
        "(?i)Name\\s+1\\s+(?:Job\\s+or\\s+1\\s+Element|Element\\s+or\\s+1\\s+Job)[.!]?\\s+" +
        "Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,?\\s+" +
        "all\\s+(?:the\\s+)?Forwards?\\s+you\\s+control\\s+gains?\\s+\\+?(?<amount>\\d+)\\s+[Pp]ower\\s+" +
        "and\\s+(?:the\\s+)?named\\s+(?:Job\\s+or\\s+(?:an?\\s+)?Element|(?:an?\\s+)?Element\\s+or\\s+Job)[.!]?"
    );
    /**
     * Matches "you may give control of [Self] to your opponent." — Leslie 16-084R, offered at the
     * end of each of her controller's turns.
     *
     * <p>The optional, self-offering sibling of {@link #STANDALONE_OPPONENT_GAINS_CONTROL}, which
     * is the same transfer stated as a fact rather than a choice. Group: {@code name}.
     */
    static final Pattern MAY_GIVE_SOURCE_CONTROL_TO_OPPONENT = Pattern.compile(
        "(?i)^you\\s+may\\s+give\\s+control\\s+of\\s+(?<name>.+?)" +
        "\\s+to\\s+your\\s+opponent[.!]?$"
    );

    /**
     * Matches "select 1 Card Name X in your Break Zone and play it onto the field." — the payoff
     * half of 14-101R Ultros, who mills five cards looking for another copy of himself.
     *
     * <p>Anchored and read with {@code matches()}: the sentence is the second half of a pair, and
     * under {@code find()} it would be claimed out of the middle of the longer text whose first
     * half puts the cards there for it to find.
     */
    static final Pattern SELECT_NAMED_FROM_BZ_PLAY = Pattern.compile(
        "(?i)^(?:select|choose)\\s+(?<count>\\d+)\\s+Card\\s+Name\\s+(?<name>.+?)\\s+in\\s+your\\s+" +
        "Break\\s+Zone\\s+and\\s+play\\s+(?:it|them)\\s+onto\\s+the\\s+field[.!]?\\s*$"
    );

    /**
     * A "Then, …" sentence following a self-mill — 14-101R Ultros, "put the top 5 cards of your
     * deck into the Break Zone. Then, select 1 Card Name Ultros in your Break Zone and play it onto
     * the field."
     *
     * <p>{@link #SELF_MILL_PATTERN} is deliberately unanchored, the wording appearing mid-sentence
     * in a good many abilities, so on this text it claimed the mill and discarded what the mill was
     * for. Read by {@code tryParseSelfMill} to decline, which leaves the text to the
     * compound-sentence fallback where the two halves compose in order.
     *
     * <p>Only worth declining because the second half now resolves. An earlier attempt at this
     * guard was reverted: the tail had no parser then, so the fallback composed the mill with a
     * consumer that did nothing, and the only visible effect was that the partial-parse detector
     * stopped reporting a card that still did not work.
     */
    static final Pattern SELF_MILL_THEN_CONTINUATION = Pattern.compile(
        "(?i)of\\s+your\\s+deck\\s+into\\s+the\\s+Break\\s+Zone[.!]\\s+Then\\b"
    );

    /**
     * Matches "choose up to N [Element] [type] of cost X and up to M [Element] [type] of cost Y in
     * your Break Zone. Play them onto the field." — Xande 10-008L, the only printing that makes two
     * cost-specific picks out of one Break Zone in a single sentence.
     *
     * <p>Two pools, not one: a cost-1 Forward and a cost-3 Forward, each optional. The choose
     * grammar reads one filter per sentence, so it took the first half and left the rest to be
     * claimed off the tail — Xande played the cost-1 Forward and the cost-3 pick was never offered.
     * Groups: {@code count1}/{@code elem1}/{@code type1}/{@code cost1}, and the same numbered 2.
     */
    static final Pattern CHOOSE_TWO_COSTS_FROM_BZ_PLAY_BOTH = Pattern.compile(
        "(?i)choose\\s+up\\s+to\\s+(?<count1>\\d+)\\s+(?:(?<elem1>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<type1>Forwards?|Backups?|Monsters?|Characters?)\\s+of\\s+cost\\s+(?<cost1>\\d+)\\s+and\\s+" +
        "up\\s+to\\s+(?<count2>\\d+)\\s+(?:(?<elem2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<type2>Forwards?|Backups?|Monsters?|Characters?)\\s+of\\s+cost\\s+(?<cost2>\\d+)\\s+" +
        "in\\s+your\\s+Break\\s+Zone[.!]\\s*Play\\s+them\\s+onto\\s+the\\s+field[.!]?"
    );

    /**
     * Matches "if you [don't ]have a 《C》, [effect]" — Kain 15-048L, who changes hands at the end
     * of any turn his controller finishes without a Crystal.
     * Groups: {@code negated} (present for "don't"), {@code inner}.
     */
    static final Pattern CRYSTAL_HELD_GATE = Pattern.compile(
        "(?i)^if\\s+you\\s+(?<negated>don'?t\\s+)?have\\s+(?:a\\s+)?《C》,\\s*(?<inner>.+)$"
    );

    /**
     * Matches "if N or more [X] Counters are placed on [Self], [effect]" — Number 24 20-036H,
     * whose Barrier Counters shut him down once he has three.
     * Groups: {@code count}, {@code counter}, {@code name}, {@code inner}.
     */
    static final Pattern COUNTERS_ON_SELF_GATE = Pattern.compile(
        "(?i)^if\\s+(?<count>\\d+)\\s+or\\s+more\\s+(?<counter>.+?)\\s+Counters?\\s+" +
        "(?:are|is)\\s+placed\\s+on\\s+(?<name>.+?),\\s*(?<inner>.+)$"
    );
    /**
     * Matches "if a [X] Counter is placed on [Self], [effect]" — the article form of
     * {@link #COUNTERS_ON_SELF_GATE}, which reads only the counted "if N or more". One counter is
     * what "a" asks for, so the two are the same question at different thresholds and neither can
     * match the other's wording.
     *
     * <p>Kain 13-073H is the printing this was written for. Four other cards print the sentence as
     * a <em>field</em> ability, where it is a standing condition rather than a one-shot — Llednar
     * 13-108L, The Emperor 17-130L, Number 24 20-036H and, inside a granted ability, Medusa
     * 22-034H. Nothing in an effect text says which kind of ability it came from, so what keeps
     * this gate off them is its reader requiring the inner clause to parse: all four inners are
     * "cannot be broken" or a quoted grant, none of which the chain reads.
     *
     * <p>Groups: {@code counter}, {@code name}, {@code inner}.
     */
    static final Pattern COUNTER_PRESENT_ON_SELF_GATE = Pattern.compile(
        "(?i)^if\\s+an?\\s+(?<counter>.+?)\\s+Counter\\s+is\\s+placed\\s+on\\s+(?<name>.+?)," +
        "\\s*(?<inner>.+)$",
        Pattern.DOTALL
    );
    /**
     * Matches Omega 14-117L's two-branch counter gate: "if there is no [X] Counter placed on
     * [Self], &lt;absent effect&gt;. If N or more [X] Counters are placed on [Self], &lt;present
     * effect&gt; instead." Groups: {@code counter}/{@code counter2}, {@code name}/{@code name2},
     * {@code absent}, {@code count}, {@code present}.
     *
     * <p>One pattern for both sentences because they are one decision: the branches are exclusive
     * and the second says "instead" of the first. {@link #COUNTERS_ON_SELF_GATE} reads the second
     * sentence alone and declines anything with a sentence break in it, which is what kept it off
     * this text — correctly, since half of an alternation is not the alternation.
     *
     * <p>Left to the general chain the whole thing was claimed by {@code tryParsePlaceCounters},
     * which matches with {@code find()} and saw only the first branch's effect. Omega banked a
     * Weapon Counter at the end of every turn and never once spent it.
     *
     * <p>The counter and the card are named four times over and the caller requires all four to
     * agree; a gate that counted one counter and a payoff that spent another is not something this
     * can express.
     */
    static final Pattern COUNTER_ABSENT_ELSE_PRESENT_GATE = Pattern.compile(
        "(?i)^if\\s+there\\s+(?:is|are)\\s+no\\s+(?<counter>.+?)\\s+Counters?\\s+" +
        "placed\\s+on\\s+(?<name>.+?),\\s*(?<absent>.+?)[.!]\\s+" +
        "If\\s+(?<count>\\d+)\\s+or\\s+more\\s+(?<counter2>.+?)\\s+Counters?\\s+" +
        "(?:are|is)\\s+placed\\s+on\\s+(?<name2>.+?),\\s*(?<present>.+?)\\s+instead[.!]?$",
        Pattern.DOTALL
    );

    /**
     * Matches "all Characters [your ]opponent controls lose their Jobs until the end of the turn."
     * — Exdeath 3-100L, the corpus's only Job removal.
     * Group: {@code targets}.
     */
    static final Pattern ALL_OPP_LOSE_JOBS_UNTIL_EOT = Pattern.compile(
        "(?i)^all\\s+(?:the\\s+)?(?<targets>Characters?|Forwards?|Backups?|Monsters?)\\s+" +
        "(?:your\\s+)?opponent\\s+controls?\\s+lose\\s+(?:their|its)\\s+Jobs?\\s+" +
        "until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?$"
    );

    /**
     * Matches "[Self] loses all its abilities until the end of the turn." standing alone —
     * Airborne Trooper 9-024C, whose own trigger strips him whenever another Forward joins him.
     *
     * <p>Every other printing of this sentence is a choose followup, where "it" is the card the
     * choice named. This one names its own card and has no choice in front of it.
     * Group: {@code name}.
     */
    static final Pattern STANDALONE_SELF_LOSES_ALL_ABILITIES = Pattern.compile(
        "(?i)^(?<name>.+?)\\s+loses\\s+all\\s+(?:its|their|his|her)\\s+abilities\\s+" +
        "until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?$"
    );

    /** Matches the standalone "Name 1 Job" / "Select a Job" ETF effect. */
    static final Pattern NAME_JOB_STANDALONE = Pattern.compile(
        "(?i)^(?:name\\s+1|select\\s+a)\\s+Job[.!]?$"
    );

    /**
     * Matches a reference back to a Job named earlier — "&lt;N&gt; Forward(s) with the named Job",
     * Jack Garland 27-111L's "choose 1 Forward with the named Job. Remove it from the game."
     *
     * <p>Locates the phrase rather than the whole sentence, because it is used to rewrite the text
     * with the Job substituted in ("choose 1 Job Knight Forward. …") and hand the result back to
     * the ordinary chain. {@code noun} is what the Job qualifies, and is carried across the
     * rewrite so the target type survives it.
     *
     * <p>Only reads <em>back</em>. The other seven printings of "the named Job" name it in the
     * same sentence they spend it in — Shadow Lord 17-079L breaks with it, Xande 27-010L strips
     * abilities with it — and there is nothing recorded to read at the point those resolve, so
     * {@link #NAMES_A_JOB_ITSELF} keeps them out.
     */
    static final Pattern NAMED_JOB_REFERENCE = Pattern.compile(
        "(?i)(?<noun>Forwards?|Backups?|Monsters?|Characters?)\\s+with\\s+" +
        "(?:the\\s+)?named\\s+Job\\b"
    );

    /** Matches an ability that names a Job itself, rather than reading one named earlier. */
    static final Pattern NAMES_A_JOB_ITSELF = Pattern.compile(
        "(?i)\\bname\\s+1\\s+Job\\b"
    );

    // =========================================================================================
    // Reveal top N: add to hand
    // =========================================================================================
    /**
     * Matches "Name 1 Job or Category. Reveal the top N cards of your deck.
     * Add up to M Characters of the named Job or Category among them to your hand
     * and return the other cards to the bottom of your deck in any order."
     */
    static final Pattern NAME_JOB_OR_CATEGORY_REVEAL_ADD_TO_HAND = Pattern.compile(
        "(?i)Name\\s+1\\s+(?:Job\\s+or\\s+Category|Category\\s+or\\s+Job)[.!]?\\s+" +
        "Reveal\\s+the\\s+top\\s+(?<reveal>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Add\\s+up\\s+to\\s+(?<maxAdd>\\d+)\\s+Characters?\\s+of\\s+the\\s+named\\s+" +
        "(?:Job\\s+or\\s+Category|Category\\s+or\\s+Job)\\s+among\\s+them\\s+to\\s+your\\s+hand\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck\\s+" +
        "in\\s+any\\s+order[.!]?"
    );
    /**
     * Matches "reveal the top N cards of your deck. Add 1 Category X [Type] among them to your hand
     * and return the other cards to the bottom of your deck in any order."
     * Groups: {@code n} (card count), {@code cat} (category identifier, e.g. "MBM"), {@code type}
     * (the card type, or {@code null} for "cards").
     */
    static final Pattern REVEAL_TOP_N_CATEGORY_TO_HAND = Pattern.compile(
        "(?i)^\\s*(?:you\\s+may\\s+)?reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        // Same widening as its typed sibling, plus a real count: Meia 19-121H and Despachiaire
        // 28-067C print "Add up to 2 Category X cards", which the hardcoded 1 could not match.
        //
        // Captured rather than discarded: "up to" is the whole difference between an offer the
        // player may decline and an instruction they must carry out, and the dialog needs to know
        // which it is. 23 printings here say "Add N" and 2 say "Add up to N".
        "Add\\s+(?<upto>up\\s+to\\s+)?(?<max>\\d+)\\s+Category\\s+(?<cat>\\S+)(?:\\s+(?:(?<type>Forward|Backup|Character|Monster|Summon)s?|cards?))?\\s+among\\s+them\\s+to\\s+your\\s+hand\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck(?:\\s+in\\s+any\\s+order)?[.!]?\\s*$"
    );
    /**
     * Matches "Reveal the top N cards of your deck. Add M [Type] [of cost C or less] among them
     * to your hand and return the other cards to the bottom of your deck in any order."
     * The "of cost C or less" clause is optional.
     * Groups: {@code n} (reveal count), {@code max} (max to add), {@code type} (card type),
     * {@code cost} (max cost; {@code null} when the clause is absent).
     *
     * <p>An untyped "Add M card(s) of cost C or less" (28-046C Zidane) selects on cost alone and
     * sets {@code anycard}/{@code anycost} instead of {@code type}/{@code cost}. The cost clause is
     * mandatory in that arm on purpose: a bare "Add 1 card among them …" restricts nothing and
     * belongs to {@code tryParseLookTopDeckAddToHandRestBottom}, which sits later in the chain and
     * would be shadowed if this pattern accepted it.
     */
    /**
     * A reveal-and-add followed by "Then, &lt;effect&gt;." — 11-009L Shadow and 15-135S Tseng ("Then,
     * you may play 1 Backup of cost 2 or less from your hand onto the field"). Every reveal pattern
     * is anchored at the end, so the tail made them all decline and PlayFromHand's find() claimed the
     * whole text off its last sentence, dropping the reveal. Groups {@code reveal} and {@code then}
     * are parsed on their own.
     */
    static final Pattern REVEAL_ADD_THEN = Pattern.compile(
        "(?i)^(?<reveal>(?:you\\s+may\\s+)?reveal\\s+the\\s+top\\s+\\d+\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Add\\s+[^.]+?\\s+among\\s+them\\s+to\\s+your\\s+hand\\s+and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+" +
        "the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck(?:\\s+in\\s+any\\s+order)?[.!])\\s+" +
        "Then,\\s+(?<then>.+)$"
    );
    static final Pattern REVEAL_TOP_N_TYPE_TO_HAND = Pattern.compile(
        "(?i)^\\s*(?:you\\s+may\\s+)?reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        // "up to" is optional in the wording and captured in {@code upto}. It used to be discarded,
        // on the reasoning that revealTopAddUpToMatchingRestBottom treats the count as a ceiling
        // either way — true of the ceiling, but it threw away the only thing distinguishing an
        // offer from an instruction, and the dialog then let 18 printings here decline a take the
        // card obliges. Without the optional arm at all the printed "Add up to 2 Forwards ..."
        // forms fell past every reveal parser into the compound-sentence fallback, which read
        // their second sentence as a return-a-named-card.
        "Add\\s+(?<upto>up\\s+to\\s+)?(?<max>\\d+)\\s+" +
        "(?:(?<type>Forwards?|Backups?|Monsters?|Characters?|Summons?)" +
            // "or more" is a floor rather than a ceiling — 11-023H Verstael's "Characters of cost 5
            // or more"; {@code costdir} says which.
            "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+(?<costdir>less|more))?" +
        "|(?<anycard>cards?)\\s+of\\s+cost\\s+(?<anycost>\\d+)\\s+or\\s+less)" +
        "\\s+among\\s+them\\s+to\\s+your\\s+hand\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck(?:\\s+in\\s+any\\s+order)?[.!]?\\s*$"
    );
    /**
     * Matches "Reveal the top N cards of your deck. Add {\\code 1|all} [Job X] [or|and Card Name Y]
     * among them to your hand and return the other cards to the bottom of your deck in any order."
     *
     * <p>The {\\code all} arm covers 9-051R Fat Chocobo ("Add all Card Name Chocobo") and 28-093H
     * Lightning ("Add all the Card Name Odin and Card Name Lightning"). Without it both fell past
     * this pattern to the standalone return-to-hand rule, which read the whole phrase "all Card
     * Name Chocobo among them" as a card name and looked for it on the field.
     *
     * <p>"and" joins the two filter terms as an alternative to "or" for the same reason it reads as
     * a disjunction downstream: "add all the Odin and all the Lightning" takes every card matching
     * either term, which is exactly what the {\\code first}/{\\code second} filters already express.
     */
    static final Pattern REVEAL_TOP_N_JOB_OR_NAME_TO_HAND = Pattern.compile(
        "(?i)^\\s*(?:you\\s+may\\s+)?reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Add\\s+(?:(?<all>all)(?:\\s+the)?|1)\\s+" +
        "(?<first>(?:Job|Card\\s+Name)\\s+.+?)" +
        "(?:\\s+(?:or|and)\\s+(?<second>(?:Job|Card\\s+Name)\\s+.+?))?" +
        "(?:\\s+(?:Forward|Backup|Character|Monster|card))?\\s+among\\s+them\\s+to\\s+your\\s+hand\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck(?:\\s+in\\s+any\\s+order)?[.!]?\\s*$"
    );
    /**
     * Matches "Reveal the top N cards of your deck. Add M [Element] [Type|card[s]] among them to
     * your hand and return the other cards to the bottom of your deck in any order", plus the
     * "Add 1 [Element] or Category [X] card …" variant (Wakka) where the optional {@code or Category}
     * clause makes the element and category <em>alternatives</em> (a card qualifies if it contains
     * the element OR belongs to the category).
     * Groups: {@code n} (reveal count), {@code max} (max to add), {@code element} (element name),
     * {@code type} (card type; only in the plain form), {@code cat} (category; only in the "or Category" form).
     *
     * <p>{@code element} is a list, not a single name: Arc 18-035R prints "Add 1 Fire, Earth or
     * Water card", a card that qualifies on any one of the three. The parser splits the list and
     * hands the terms down bar-separated, which is what the element gate already reads.
     *
     * <p>The list is an <em>alternation</em>, never a quota. "Add up to 1 Wind card and up to 1
     * Earth card" (Shantotto 14-067H) grants one allowance per element, a different effect that
     * this pattern must not claim -- which is why the joiner accepts only "," and "or".
     */
    static final Pattern REVEAL_TOP_N_ELEMENT_TO_HAND = Pattern.compile(
        "(?i)^\\s*(?:you\\s+may\\s+)?reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        // "up to" makes the take an offer — 26-018H Phoenix (XVI); captured in {@code upto}.
        "Add\\s+(?<upto>up\\s+to\\s+)?(?<max>\\d+)\\s+(?<element>(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark|Multi-Element)(?:\\s*,\\s*(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark|Multi-Element))*" +
            "(?:\\s+or\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark|Multi-Element))?)\\s+" +
        "(?:" +
            // Phoenix prints the noun on both sides: "Fire cards and/or Category XVI cards".
            "(?:cards?\\s+)?(?:and/)?or\\s+Category\\s+(?<cat>\\S+)(?:\\s+(?:Forward|Backup|Character|Monster|card)s?)?" +
            "|" +
            "(?:(?<type>Forwards?|Backups?|Monsters?|Characters?)|cards?)" +
        ")\\s+" +
        "among\\s+them\\s+to\\s+your\\s+hand\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck(?:\\s+in\\s+any\\s+order)?[.!]?\\s*$"
    );
    /**
     * Matches "Reveal the top N cards of your deck. Add up to M cards other than Card Name [name]
     * among them to your hand, and put the rest of the cards into the Break Zone."
     * Groups: {@code n}, {@code max}, {@code name}.
     */
    static final Pattern REVEAL_TOP_N_ADD_UP_TO_EXCLUDING_NAME_REST_BZ = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Add\\s+up\\s+to\\s+(?<max>\\d+)\\s+cards?\\s+other\\s+than\\s+Card\\s+Name\\s+(?<name>.+?)\\s+" +
        "among\\s+them\\s+to\\s+your\\s+hand,?\\s+" +
        "and\\s+put\\s+the\\s+rest\\s+of\\s+the\\s+cards?\\s+into\\s+the\\s+Break\\s+Zone[.!]?\\s*$"
    );
    /**
     * Matches "Reveal the top N cards of your deck. Add up to M [Job J|Category C] [Type]
     * [other than Card Name X] among them to your hand. Then[,] shuffle the other cards [revealed]
     * and return them to the bottom of your deck." — Bartz 27-110H, Ace 9-003L.
     *
     * <p>The tail is what makes this its own pattern rather than a widening of
     * {@link #REVEAL_TOP_N_TYPE_TO_HAND}: "shuffle the other cards" randomises the leftovers before
     * they go under the deck, where "return the other cards to the bottom of your deck in any
     * order" lets the player choose that order. Same cards, same destination, different
     * information — so they cannot share an executor.
     *
     * <p>The Job group is lazy and the exclusion optional, which is what lets Ace's
     * "Job Class Zero Cadet other than Card Name Ace" split at the right word: the shortest Job
     * that still leaves "other than Card Name ..." to match is the correct one.
     * <ul>
     *   <li>Group {@code n}       — number of cards revealed</li>
     *   <li>Group {@code max}     — the "up to" ceiling on what may be taken</li>
     *   <li>Group {@code cat}     — Category filter, or null</li>
     *   <li>Group {@code job}     — Job filter, or null</li>
     *   <li>Group {@code type}    — card-type filter, or null for a bare "cards"</li>
     *   <li>Group {@code exclude} — a Card Name that may not be taken, or null</li>
     * </ul>
     */
    /**
     * Matches "Reveal the top N cards of your deck. Remove 1 card with Warp among them from the
     * game and place M Warp Counter(s) on it. Then shuffle the other cards and return them to the
     * bottom of your deck." — Setzer 29-103H.
     *
     * <p>The counter count is captured rather than assumed: the card places one, but the number is
     * the only thing about this sentence that could reasonably differ on a reprint.
     */
    /**
     * "&lt;effect&gt; If you have received N points of damage or more, perform this action twice
     * instead." — Vaan 10-133S.
     *
     * <p>A repeat rider rather than a variant effect: the sentence before it is the action, and
     * past the threshold it simply happens again. Group {@code base} is handed back to
     * {@link ActionResolver#parse}, so the rider costs nothing to support for any effect that
     * already parses on its own.
     *
     * <p>{@code base} is lazy and the rider is anchored to the end, so the split lands on the
     * last sentence rather than swallowing one that merely mentions damage.
     */
    /**
     * Matches "Reveal the top N cards of your deck. Play up to M Category C [Type] among them onto
     * the field. Then, shuffle the other cards revealed and return them to the bottom of your deck.
     * The [Type]'s Element becomes E and it gains Job J. (This effect does not end at the end of
     * the turn.)" — Chaos Advent 27-006R.
     *
     * <p>Kept whole rather than split at the full stops. The last sentence is about the card the
     * second one played — "The Forward's" has no referent without it — so a parser that took the
     * reveal alone would drop the grant, and one that took the grant alone would not know which
     * Forward it meant.
     *
     * <p>The parenthetical is what makes the grant permanent, and it is required: the same sentence
     * without it would be an until-end-of-turn grant and a different effect.
     */
    static final Pattern REVEAL_PLAY_CATEGORY_TYPE_REST_SHUFFLED_BOTTOM_GRANT_ELEMENT_JOB = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Play\\s+(?:up\\s+to\\s+)?(?<max>\\d+)\\s+Category\\s+(?<cat>\\S+)\\s+" +
        "(?<type>Forward|Backup|Monster|Character)s?\\s+among\\s+them\\s+onto\\s+(?:the)?\\s*field[.!]?\\s+" +
        "Then,?\\s+shuffle\\s+the\\s+other\\s+cards?(?:\\s+revealed)?\\s+and" +
        "\\s+return\\s+them\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "The\\s+\\S+'?s?\\s+Element\\s+becomes\\s+(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
        "\\s+and\\s+it\\s+gains\\s+Job\\s+(?<job>.+?)[.!]?\\s*" +
        "\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?\\)[.!]?\\s*$"
    );
    static final Pattern PERFORM_THIS_ACTION_TWICE_AT_DAMAGE = Pattern.compile(
        "(?i)^(?<base>.+?)\\s*If\\s+you\\s+have\\s+received\\s+(?<dmg>\\d+)\\s+points?\\s+of" +
        "\\s+damage\\s+or\\s+more,\\s+perform\\s+this\\s+action\\s+twice\\s+instead[.!]?\\s*$",
        Pattern.DOTALL
    );
    static final Pattern REVEAL_TOP_N_REMOVE_WARP_CARD_PLACE_COUNTERS_REST_SHUFFLED_BOTTOM = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Remove\\s+1\\s+card\\s+with\\s+Warp\\s+among\\s+them\\s+from\\s+the\\s+game\\s+and\\s+" +
        "place\\s+(?<counters>\\d+)\\s+Warp\\s+Counters?\\s+on\\s+it[.!]?\\s+" +
        "Then,?\\s+shuffle\\s+the\\s+other\\s+cards?(?:\\s+revealed)?\\s+and\\s+" +
        "return\\s+them\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck[.!]?\\s*$"
    );
    static final Pattern REVEAL_TOP_N_ADD_UP_TO_MATCHING_REST_SHUFFLED_BOTTOM = Pattern.compile(
        "(?i)^\\s*(?:you\\s+may\\s+)?reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Add\\s+up\\s+to\\s+(?<max>\\d+)\\s+" +
        "(?:Category\\s+(?<cat>\\S+)\\s+|Job\\s+(?<job>.+?)\\s+)?" +
        "(?:(?<type>Forwards?|Backups?|Monsters?|Characters?|Summons?)\\s+|cards?\\s+)?" +
        "(?:other\\s+than\\s+Card\\s+Name\\s+(?<exclude>.+?)\\s+)?" +
        "among\\s+them\\s+to\\s+your\\s+hand[.!]?\\s+" +
        "Then,?\\s+shuffle\\s+the\\s+other\\s+cards?(?:\\s+revealed)?\\s+and\\s+" +
        "return\\s+them\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck[.!]?\\s*$"
    );
    /**
     * Matches "Reveal the top N cards of your deck. Add up to M [Category X] [Type] among them to
     * your hand and put the rest of the cards into the Break Zone." — Nael 9-014L (bare type),
     * Zenos 14-015R (category and type), Meia 19-121H (category alone).
     *
     * <p>The rest-to-Break-Zone counterpart of {@link #REVEAL_TOP_N_TYPE_TO_HAND}, whose leftovers
     * go to the bottom of the deck instead. Before it existed the whole family fell through to
     * parse()'s compound-sentence fallback, which split the text on the full stop and read
     * "Add up to 2 Forwards among them to your hand" as a request to return a card <em>named</em>
     * "up to 2 Forwards among them" — so the reveal happened and nothing was ever added.
     *
     * <p>Order against {@link #REVEAL_TOP_N_ADD_UP_TO_EXCLUDING_NAME_REST_BZ} does not matter: that
     * one requires "other than Card Name X" between the count and "among them", which this
     * pattern's {@code cards?} arm cannot match, so the two are disjoint either way round.
     * <ul>
     *   <li>Group {@code n}    — number of cards revealed</li>
     *   <li>Group {@code max}  — the "up to" ceiling on what may be taken</li>
     *   <li>Group {@code cat}  — optional Category filter</li>
     *   <li>Group {@code type} — optional card-type filter; absent for a bare "cards"</li>
     * </ul>
     */
    static final Pattern REVEAL_TOP_N_ADD_UP_TO_MATCHING_REST_BZ = Pattern.compile(
        "(?i)^\\s*(?:you\\s+may\\s+)?reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Add\\s+up\\s+to\\s+(?<max>\\d+)\\s+" +
        "(?:Category\\s+(?<cat>\\S+)\\s+)?" +
        "(?:(?<type>Forwards?|Backups?|Monsters?|Characters?|Summons?)|cards?)\\s+" +
        "among\\s+them\\s+to\\s+your\\s+hand,?\\s+and\\s+" +
        "put\\s+the\\s+rest\\s+(?:of\\s+the\\s+cards?\\s+)?into\\s+the\\s+Break\\s+Zone[.!]?\\s*$"
    );
    /**
     * Matches "Reveal the top N cards of your deck. Add 1 [Type], 1 [Type], and 1 [Type] among
     * them to your hand, and put the rest of the cards into the Break Zone." — 10-138S Ramza.
     *
     * <p>A quota per card <em>type</em> rather than one count over a single filter, which is what
     * separates it from {@link #LOOK_TOP_DECK_ADD_TO_HAND_REST_BREAK} and its siblings: reveal two
     * Forwards and a Backup and you take one of each, not two Forwards. The types are mutually
     * exclusive, so each revealed card answers to at most one quota.
     *
     * <p>Group {@code types} holds the whole list; the parser splits it, which keeps the pattern
     * from having to name a fixed number of quotas.
     */
    static final Pattern REVEAL_TOP_N_ADD_ONE_PER_TYPE_REST_BZ = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Add\\s+(?<types>1\\s+(?:Forward|Backup|Monster|Summon)" +
        "(?:,?\\s+(?:and\\s+)?1\\s+(?:Forward|Backup|Monster|Summon))+)\\s+" +
        "among\\s+them\\s+to\\s+your\\s+hand,?\\s+" +
        "and\\s+put\\s+the\\s+rest\\s+of\\s+the\\s+cards?\\s+into\\s+the\\s+Break\\s+Zone[.!]?\\s*$"
    );

    /** One "1 [Type]" quota inside {@link #REVEAL_TOP_N_ADD_ONE_PER_TYPE_REST_BZ}'s list. */
    static final Pattern REVEAL_ONE_PER_TYPE_QUOTA = Pattern.compile(
        "(?i)1\\s+(?<type>Forward|Backup|Monster|Summon)"
    );

    /** The Elements a reveal allowance may name: "Wind", "Wind or Lightning", "Multi-Element". */
    static final String REVEAL_QUOTA_ELEMENTS =
        "(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark|Multi-Element)" +
        "(?:\\s+or\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark|Multi-Element))*";
    /** One allowance in a reveal's quota list: "up to 1 Wind card", "up to 1 Forward". */
    static final String REVEAL_QUOTA =
        "up\\s+to\\s+\\d+\\s+(?:" + REVEAL_QUOTA_ELEMENTS + "\\s+cards?" +
        "|(?:Forward|Backup|Monster|Character|Summon)s?)";
    /**
     * Matches "Reveal the top N cards of your deck. Add up to M [Element] card and up to M
     * [Element] card among them to your hand and [return the other cards to the bottom of your
     * deck in any order | put the rest of the cards into the Break Zone]." -- Shantotto 14-067H,
     * Terra 27-014H, Cindy 27-063H.
     *
     * <p>A quota per Element, the way {@link #REVEAL_TOP_N_ADD_ONE_PER_TYPE_REST_BZ} is a quota per
     * card type: reveal two Wind cards and no Earth one and you take a single card, not two. That
     * is what separates it from {@link #REVEAL_TOP_N_ELEMENT_TO_HAND}, whose Element list is one
     * allowance any of the named Elements fills.
     *
     * <p>Both destinations sit in one pattern because the take is identical and only the leftovers
     * differ; group {@code bz} says which. Splitting them would have been two patterns whose
     * quota-list halves had to stay in step.
     *
     * <p>Before this existed the whole family fell through to parse()'s compound-sentence
     * fallback, which read "Add up to 1 Wind card and up to 1 Earth card among them to your hand"
     * as a request to return a card <b>named</b> "up to 1 Wind card and up to 1 Earth card among
     * them" -- so the reveal never happened, nothing was ever added, and the effect reported
     * success. The same fallback bug the rest-to-Break-Zone family was written to close.
     *
     * <p>Group {@code quotas} holds the whole list; the parser splits it with
     * {@link #REVEAL_ONE_PER_ELEMENT_QUOTA}, which keeps the pattern from naming a fixed number
     * of allowances. An allowance names Elements, "Multi-Element" among them (Cid Garlond 30-079C),
     * or a card type (Fickblix 30-044L's "up to 1 Forward and up to 1 Monster").
     *
     * <p>The pattern takes a single allowance too, for Edgar 30-003H's "Add up to 2 Fire cards …
     * put the rest of the cards into the Break Zone". The parser keeps only that one-allowance
     * shape and declines the rest, which the flat reveals below already read.
     */
    static final Pattern REVEAL_TOP_N_ADD_PER_ELEMENT_QUOTA = Pattern.compile(
        "(?i)^\\s*(?:you\\s+may\\s+)?reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Add\\s+(?<quotas>" + REVEAL_QUOTA + "(?:\\s+and\\s+" + REVEAL_QUOTA + ")*)\\s+" +
        "among\\s+them\\s+to\\s+your\\s+hand,?\\s+and\\s+" +
        "(?:return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck(?:\\s+in\\s+any\\s+order)?" +
        "|(?<bz>put\\s+the\\s+rest\\s+(?:of\\s+the\\s+cards?\\s+)?into\\s+the\\s+Break\\s+Zone))" +
        "[.!]?\\s*$"
    );

    /**
     * One "up to N [Element(s)] card" or "up to N [Type]" allowance inside
     * {@link #REVEAL_TOP_N_ADD_PER_ELEMENT_QUOTA}'s list. Group {@code elems} or {@code type} says
     * which kind it is.
     */
    static final Pattern REVEAL_ONE_PER_ELEMENT_QUOTA = Pattern.compile(
        "(?i)up\\s+to\\s+(?<count>\\d+)\\s+(?:(?<elems>" + REVEAL_QUOTA_ELEMENTS + ")\\s+cards?" +
        "|(?<type>Forward|Backup|Monster|Character|Summon)s?)"
    );
    /**
     * "Reveal the top N cards of your deck. Play as many Job [J] [Type]s as you want — or up to
     * [M] Job [J] [[Type]] — with a total cost of [C] or less among them onto the field and return
     * the other cards to the bottom of your deck in any order." — Warrior of Light 10-065L and
     * Curilla 22-097L.
     *
     * <p>The budgeted member of the reveal-and-play family: every sibling caps how many cards are
     * played, this caps what they cost together. Curilla caps both at once, so {@code max} is
     * optional — absent for Warrior of Light's uncapped "as many ... as you want".
     *
     * <p>{@code type} is optional too, because Curilla prints no type noun ("Play up to 2 Job
     * Knight"). The quantifier and the trailing "as you want" are separately optional rather than
     * one alternation, since Java forbids reusing a group name across two branches; the anchored
     * {@code matches()} is what keeps that looseness from claiming anything else.
     * Groups: {@code n}, {@code max} (optional), {@code job}, {@code type} (optional),
     * {@code totalcost}.
     */
    /**
     * "Reveal the top N cards of your deck. Play up to 1 [Type], up to 1 [Type] and up to 1 [Type]
     * with a total cost of C or less among them onto the field and [return the other cards to the
     * bottom of your deck in any order | put the rest of the cards into the Break Zone]." —
     * Mid Previa 26-115H.
     *
     * <p>A quota per card type as well as a budget, which is what separates it from
     * {@link #REVEAL_PLAY_JOB_TYPE_TOTAL_COST_REST_BOTTOM}: there one filter admits every pick, so
     * three cheap Forwards would all be played. Here each type has its own slot and two of them go
     * unfilled.
     *
     * <p>Group {@code quotas} holds the whole list, split by {@link #REVEAL_UP_TO_PER_TYPE_QUOTA},
     * so the pattern does not name a fixed number of allowances. Two are required — a single "play
     * up to 1 Forward with a total cost of …" is the sibling above's shape, not this one's.
     */
    /**
     * "Reveal the top N cards of your deck. Play up to 1 [Category C] [Type] [of cost K or less] and
     * up to 1 … among them onto the field. Then, shuffle the other cards and return them to the
     * bottom of your deck." — Jayden Rundall 30-104H, the corpus's one printing.
     *
     * <p>A quota list with no budget, which is what separates it from
     * {@link #REVEAL_PLAY_PER_TYPE_QUOTA_TOTAL_COST}; and the quotas overlap (Jayden's two cost bands
     * share a Category and a type), so they are read into {@link RevealQuota}s and matched as a
     * haul. Two or more allowances are required: a single one is the plain reveal-and-play family's
     * shape. Group {@code quotas} is split by {@link #REVEAL_PLAY_ONE_QUOTA}.
     */
    static final String REVEAL_PLAY_QUOTA =
        "up\\s+to\\s+\\d+\\s+(?:Category\\s+\\S+\\s+)?(?:Forward|Backup|Monster|Character)s?" +
        "(?:\\s+of\\s+cost\\s+\\d+\\s+or\\s+less)?";
    static final Pattern REVEAL_PLAY_PER_QUOTA_REST_SHUFFLED_BOTTOM = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Play\\s+(?<quotas>" + REVEAL_PLAY_QUOTA + "(?:\\s+and\\s+" + REVEAL_PLAY_QUOTA + ")+)\\s+" +
        "among\\s+them\\s+onto\\s+(?:the\\s+)?field[.!]\\s+" +
        "Then,?\\s+shuffle\\s+the\\s+other\\s+cards?(?:\\s+revealed)?\\s+and\\s+" +
        "return\\s+them\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck[.!]?\\s*$"
    );
    /** One "up to N [Category C] [Type] [of cost K or less]" allowance, its parts captured. */
    static final Pattern REVEAL_PLAY_ONE_QUOTA = Pattern.compile(
        "(?i)up\\s+to\\s+(?<count>\\d+)\\s+(?:Category\\s+(?<cat>\\S+)\\s+)?" +
        "(?<type>Forward|Backup|Monster|Character)s?(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+less)?"
    );
    static final Pattern REVEAL_PLAY_PER_TYPE_QUOTA_TOTAL_COST = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Play\\s+(?<quotas>up\\s+to\\s+\\d+\\s+(?:Forward|Backup|Monster|Character)s?" +
        "(?:,?\\s+(?:and\\s+)?up\\s+to\\s+\\d+\\s+(?:Forward|Backup|Monster|Character)s?)+)\\s+" +
        "with\\s+a\\s+total\\s+cost\\s+of\\s+(?<totalcost>\\d+)\\s+or\\s+less\\s+" +
        "among\\s+them\\s+onto\\s+(?:the\\s+)?field,?\\s+" +
        "and\\s+(?:return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck(?:\\s+in\\s+any\\s+order)?" +
        "|(?<bz>put\\s+the\\s+rest\\s+(?:of\\s+the\\s+cards?\\s+)?into\\s+the\\s+Break\\s+Zone))" +
        "[.!]?\\s*$"
    );

    /** One "up to N [Type]" allowance inside {@link #REVEAL_PLAY_PER_TYPE_QUOTA_TOTAL_COST}'s list. */
    static final Pattern REVEAL_UP_TO_PER_TYPE_QUOTA = Pattern.compile(
        "(?i)up\\s+to\\s+(?<count>\\d+)\\s+(?<type>Forward|Backup|Monster|Character)s?"
    );

    static final Pattern REVEAL_PLAY_JOB_TYPE_TOTAL_COST_REST_BOTTOM = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Play\\s+(?:as\\s+many|up\\s+to\\s+(?<max>\\d+))\\s+Job\\s+(?<job>.+?)" +
        "(?:\\s+(?<type>Forward|Backup|Monster|Character)s?)?(?:\\s+as\\s+you\\s+want)?\\s+" +
        "with\\s+a\\s+total\\s+cost\\s+of\\s+(?<totalcost>\\d+)\\s+or\\s+less\\s+" +
        "among\\s+them\\s+onto\\s+(?:the\\s+)?field,?\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?\\s*$"
    );

    /**
     * "Reveal the top N cards of your deck. Add M [filter] among them to your hand or play K
     * [filter] among them onto the field, and [return the other cards to the bottom of your deck
     * in any order | put the rest of the cards into the Break Zone]." — Serah 17-031L,
     * Garuda (XVI) 29-046L and Yuri 16-061R.
     *
     * <p>The two branches are alternatives: the player takes one and the other lapses. Both carry
     * the same optional filters, because between the three printings each one turns up on a
     * different side — Serah names a Job on the right only, Garuda an Element on both, and Yuri an
     * Element and a cost on the right while naming nothing at all on the left.
     *
     * <p>{@code handtype} therefore admits "card", which is Yuri's "Add 1 card among them": any
     * revealed card, a Summon included. The field side does not — a Summon cannot be played onto
     * the field, so a "card" there would be a filter the board cannot honour.
     *
     * <p>A cost group with no {@code …costless} beside it is an exact cost, not a ceiling. Yuri
     * prints "of cost 3", and reading it as "3 or less" would let her play something the card
     * does not allow.
     *
     * <p>Both destinations sit in one pattern for the reason
     * {@link #REVEAL_TOP_N_ADD_PER_ELEMENT_QUOTA} keeps its two together: the take is identical
     * and only the leftovers differ, so group {@code bz} says which pile they join.
     */
    static final Pattern REVEAL_ADD_TO_HAND_OR_PLAY_ONTO_FIELD = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Add\\s+(?<handmax>\\d+)\\s+" +
        "(?:(?<handelem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Job\\s+(?<handjob>.+?)(?=\\s+(?:Forward|Backup|Monster|Character)s?\\b)\\s+)?" +
        "(?<handtype>Forward|Backup|Monster|Character|card)s?" +
        "(?:\\s+of\\s+cost\\s+(?<handcost>\\d+)(?<handcostless>\\s+or\\s+less)?)?\\s+" +
        "among\\s+them\\s+to\\s+your\\s+hand\\s+" +
        "or\\s+play\\s+(?<fieldmax>\\d+)\\s+" +
        "(?:(?<fieldelem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Job\\s+(?<fieldjob>.+?)(?=\\s+(?:Forward|Backup|Monster|Character)s?\\b)\\s+)?" +
        "(?<fieldtype>Forward|Backup|Monster|Character)s?" +
        "(?:\\s+of\\s+cost\\s+(?<fieldcost>\\d+)(?<fieldcostless>\\s+or\\s+less)?)?\\s+" +
        "among\\s+them\\s+onto\\s+(?:the\\s+)?field,?\\s+" +
        "and\\s+(?:return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck(?:\\s+in\\s+any\\s+order)?" +
        "|(?<bz>put\\s+the\\s+rest\\s+(?:of\\s+the\\s+cards?\\s+)?into\\s+the\\s+Break\\s+Zone))" +
        "[.!]?\\s*$"
    );

    /**
     * The "and" sibling of {@link #REVEAL_ADD_TO_HAND_OR_PLAY_ONTO_FIELD}: "Reveal the top 2 cards
     * of your deck. Play up to 1 Job Samurai or Card Name Samurai of cost 3 or less among them onto
     * the field, add up to 1 Job Samurai or Card Name Samurai of cost 9 or less among them to your
     * hand, and return the other cards to the bottom of your deck in any order." — 26-002R Ayame.
     *
     * <p>Both allowances are spent, each on its own card. Only the "Job X or Card Name Y" identity
     * and a cost ceiling are read on each side, which is all the one printing uses.
     * Groups: {@code n}; {@code fieldjob}/{@code fieldname}/{@code fieldcost};
     * {@code handjob}/{@code handname}/{@code handcost}.
     */
    static final Pattern REVEAL_PLAY_ONTO_FIELD_AND_ADD_TO_HAND = Pattern.compile(
        "(?i)^\\s*reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Play\\s+up\\s+to\\s+1\\s+Job\\s+(?<fieldjob>.+?)\\s+or\\s+Card\\s+Name\\s+(?<fieldname>.+?)\\s+" +
        "of\\s+cost\\s+(?<fieldcost>\\d+)\\s+or\\s+less\\s+among\\s+them\\s+onto\\s+the\\s+field,\\s+" +
        "add\\s+up\\s+to\\s+1\\s+Job\\s+(?<handjob>.+?)\\s+or\\s+Card\\s+Name\\s+(?<handname>.+?)\\s+" +
        "of\\s+cost\\s+(?<handcost>\\d+)\\s+or\\s+less\\s+among\\s+them\\s+to\\s+your\\s+hand,?\\s+" +
        "and\\s+return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?\\s*$"
    );


    // =========================================================================================
    // Damage shields, reductions and negation
    // =========================================================================================
    // ---- Damage-shield followup patterns (apply to selected "it/them" targets) --------
    /** Matches "During this turn, the next damage dealt to it/him becomes 0 instead." */
    static final Pattern FOLLOWUP_SHIELD_NEXT_DMG_ZERO = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+(?:it|him)\\s+becomes\\s+0\\s+instead\\.?"
    );
    /**
     * The source-scoped spelling of the shield above: "During this turn, the next damage dealt to
     * it by your opponent's Summons or abilities becomes 0 instead." — Auron 22-001R.
     *
     * <p>Read before the unqualified pattern, and the two cannot be folded together: that one ends
     * at "dealt to it", so under {@code find()} it would claim this sentence and hand Auron a
     * shield against combat damage he does not print.
     */
    static final Pattern FOLLOWUP_SHIELD_NEXT_OPP_EFFECT_DMG_ZERO = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+(?:it|him)\\s+by\\s+" +
        "your\\s+opponent's\\s+(?:Summons?\\s+or\\s+abilities|abilities\\s+or\\s+Summons?)\\s+" +
        "becomes\\s+0\\s+instead\\.?"
    );
    /** Matches "During this turn, the next damage dealt to you becomes 0 instead." */
    static final Pattern PLAYER_NEXT_DAMAGE_ZERO = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+you\\s+becomes\\s+0\\s+instead\\.?"
    );
    /**
     * Matches "During this turn, the next damage dealt to you becomes 0 and deal [Name] N damage
     * instead." (Auron) — the player shield plus a redirect to the named Forward on consumption.
     */
    static final Pattern PLAYER_NEXT_DAMAGE_ZERO_REDIRECT = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+you\\s+becomes\\s+0\\s+" +
        "and\\s+deal\\s+(?<name>.+?)\\s+(?<dmg>\\d+)\\s+damage\\s+instead\\.?"
    );
    /** Matches "During this turn, the next damage dealt to it by Summons or abilities is reduced by N instead." */
    static final Pattern FOLLOWUP_SHIELD_NEXT_ABILITY_DMG_REDUCTION = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+it\\s+by\\s+Summons?\\s+or\\s+abilities\\s+is\\s+reduced\\s+by\\s+(?<reduction>\\d+)\\s+instead\\.?"
    );
    /**
     * Matches "During this turn, the next time this Forward would take damage, reduce it by N
     * instead and deal [CardName] M damage." — 9-109H Cecil, who shields a Forward by taking the
     * hit himself.
     *
     * <p>Checked ahead of {@link #FOLLOWUP_SHIELD_NEXT_DMG_REDUCTION}. That one does not match this
     * wording today, but both are read with find() and both describe a one-shot reduction, so the
     * specific form goes first on principle: reaching the general one would leave Cecil unbilled.
     *
     * <p>Groups: {@code reduction} — the amount the shielded Forward's damage drops by;
     * {@code name} — the card the kickback is dealt to; {@code dmg} — how much it takes.
     */
    static final Pattern FOLLOWUP_SHIELD_NEXT_DMG_REDUCTION_KICKBACK = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+next\\s+time\\s+this\\s+Forward\\s+would\\s+take\\s+damage,\\s+" +
        "reduce\\s+it\\s+by\\s+(?<reduction>\\d+)\\s+instead\\s+and\\s+deal\\s+(?<name>.+?)\\s+(?<dmg>\\d+)\\s+damage[.!]?"
    );
    /** Matches "During this turn, the next damage dealt to it is reduced by N instead." or "Reduce the next damage dealt to it this turn by N." */
    static final Pattern FOLLOWUP_SHIELD_NEXT_DMG_REDUCTION = Pattern.compile(
        "(?i)(?:During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+(?:it|him)\\s+is\\s+reduced\\s+by|Reduce\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+(?:it|him)\\s+this\\s+turn\\s+by)\\s+(?<reduction>\\d+)(?:\\s+instead)?\\.?"
    );
    /**
     * The shield above with a named upgrade on the chosen card — 5-142H Rosa: "During this turn, the
     * next damage dealt to it is reduced by 1000 instead. If the Forward is Card Name Cecil, during
     * this turn, the next damage dealt to it is reduced by 3000 instead." Anchored over the whole
     * followup. "The Forward" is the chosen one here, not an arriving one (compare 9-038R Rinoa).
     * Groups: {@code base}, {@code name}, {@code alt}.
     */
    static final Pattern FOLLOWUP_SHIELD_NEXT_DMG_REDUCTION_NAMED_UPGRADE = Pattern.compile(
        "(?i)^During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+it\\s+is\\s+reduced\\s+by\\s+" +
        "(?<base>\\d+)\\s+instead[.!]\\s+If\\s+the\\s+(?:chosen\\s+)?Forward\\s+is\\s+(?:a\\s+)?Card\\s+Name\\s+" +
        "(?<name>[^,]+),\\s+during\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+it\\s+is\\s+" +
        "reduced\\s+by\\s+(?<alt>\\d+)\\s+instead[.!]?\\s*$"
    );
    /** Matches "During this turn, the damage dealt to it is increased by N instead." */
    static final Pattern FOLLOWUP_DEBUFF_INCOMING_DMG_INCREASE = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+damage\\s+dealt\\s+to\\s+it\\s+is\\s+increased\\s+by\\s+(?<amount>\\d+)\\s+instead\\.?"
    );
    /** Matches "During this turn, the next damage it deals to a Forward becomes 0 instead." */
    static final Pattern FOLLOWUP_SHIELD_NEXT_OUTGOING_ZERO = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+it\\s+deals\\s+to\\s+a\\s+Forward\\s+becomes\\s+0\\s+instead\\.?"
    );
    /**
     * Matches "During this turn, the next damage it deals to a Forward becomes double the damage
     * instead." — the followup form of {@link #CHOOSE_FORWARD_DOUBLE_NEXT_OUTGOING}, read from the
     * choose chain once the target filter has already been parsed.
     *
     * <p>This is the form that runs. The whole-text pattern spells its own choose clause and
     * requires the word "Forward" in it, which 9-078C Rinok's "Choose 1 Job Headhunter." does not
     * carry — and it sits behind tryParseChooseCharacter in parse() regardless, so no card in the
     * corpus reaches it.
     */
    static final Pattern FOLLOWUP_DOUBLE_NEXT_OUTGOING = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+it\\s+deals\\s+to\\s+a\\s+Forward\\s+" +
        "becomes\\s+double\\s+the\\s+damage\\s+instead[.!]?"
    );
    /**
     * Matches "During this turn, if it is dealt damage, double the damage instead." — the followup
     * form of {@link #CHOOSE_FORWARD_DOUBLE_INCOMING_THIS_TURN}, read from the choose chain once
     * the target has already been selected. 13-059H Scarmiglione.
     *
     * <p>The incoming mirror of {@link #FOLLOWUP_DOUBLE_NEXT_OUTGOING} above, and it exists for the
     * same reason that one does: the whole-text pattern spells its own choose clause and sits
     * behind {@code tryParseChooseCharacter} in {@code parse()}, so nothing in the corpus reaches
     * it. This is the form that runs.
     *
     * <p>Distinct from its outgoing twin on the verb — "if it <em>is dealt</em> damage" against
     * "the next damage it <em>deals</em>" — so the two cannot claim one another's text under
     * {@code find()}, and the order they are read in does not matter.
     */
    static final Pattern FOLLOWUP_DOUBLE_INCOMING_DAMAGE_THIS_TURN = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+if\\s+it\\s+is\\s+dealt\\s+damage,\\s+" +
        "double\\s+the\\s+damage\\s+instead[.!]?"
    );
    /**
     * Matches "If it deals damage to a Forward [opponent controls] this turn, the damage increases by
     * N instead." Group {@code opp} is present when only the opponent's Forwards take the raised
     * damage (Illusionist 20-091C).
     */
    static final Pattern FOLLOWUP_OUTGOING_DMG_BOOST_THIS_TURN = Pattern.compile(
        "(?i)If\\s+it\\s+deals\\s+damage\\s+to\\s+a\\s+Forward(?<opp>\\s+opponent\\s+controls?)?\\s+this\\s+turn,?\\s+" +
        "(?:the\\s+damage\\s+increases?|increase\\s+the\\s+damage)\\s+by\\s+(?<amount>\\d+)(?:\\s+instead)?[.!]?"
    );
    /** Matches "If [CardName] deals damage to a Forward this turn, the damage increases by N instead." */
    static final Pattern SELF_OUTGOING_DMG_BOOST_THIS_TURN = Pattern.compile(
        "(?i)If\\s+(?<subject>.+?)\\s+deals\\s+damage\\s+to\\s+a\\s+Forward\\s+this\\s+turn,?\\s+" +
        "the\\s+damage\\s+increases?\\s+by\\s+(?<amount>\\d+)(?:\\s+instead)?[.!]?$"
    );
    /** Matches "During this turn, if it is dealt damage less than its power, the damage becomes 0 instead." */
    static final Pattern FOLLOWUP_SHIELD_NONLETHAL = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+if\\s+it\\s+is\\s+dealt\\s+damage\\s+less\\s+than\\s+its\\s+power,\\s+the\\s+damage\\s+becomes\\s+0\\s+instead\\.?"
    );
    /**
     * "It gains 'If this Forward is dealt damage by your opponent's abilities, the damage becomes
     * 0 instead.' until the end of the turn."
     */
    static final Pattern FOLLOWUP_GAINS_SHIELD_ABILITY_ONLY = Pattern.compile(
        "(?i)(?:it|they)\\s+gains?\\s+['\"]If\\s+this\\s+Forward\\s+is\\s+dealt\\s+damage\\s+by\\s+your\\s+opponent's\\s+abilities,\\s+the\\s+damage\\s+becomes\\s+0\\s+instead\\.?['\"]" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?"
    );

    // =========================================================================================
    // Quoted-ability grants and control changes
    // =========================================================================================
    /**
     * "It/They gains "[ability] (This effect does not end at the end of the turn.)"" — a choose
     * followup handing the chosen Character an ability for good (Lich 21-079R).
     *
     * <p>The permanence reminder is printed <em>inside</em> the quotes, so {@code quoted} carries
     * it and the parser strips it before the clause is read as an ability. Requiring it is what
     * separates this from the turn-scoped grants: without the parenthetical the grant would expire,
     * and no card in the corpus spells a permanent grant any other way in this position.
     */
    /**
     * "It/They gains "[anything]"[ until the end of the turn]" — the shape of every quoted-ability
     * grant in the choose followup position, used to claim one before the {@code find()}-based
     * parsers can reach a clause printed inside the quotation. Group {@code quoted} is the whole
     * quotation, so a caller can test how much text it spans.
     */
    static final Pattern FOLLOWUP_GAINS_QUOTED_ABILITY = Pattern.compile(
        "(?i)^(?:it|they)\\s+gains?\\s+\"(?<quoted>.+)\"" +
        "(?:\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn)?[.!]?\\s*$"
    );
    static final Pattern FOLLOWUP_GAINS_QUOTED_ABILITY_PERMANENT = Pattern.compile(
        "(?i)^(?:it|they)\\s+gains?\\s+\"(?<quoted>.+?" +
        "\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\))\"[.!]?\\s*$"
    );
    /** The permanence reminder {@link #FOLLOWUP_GAINS_QUOTED_ABILITY_PERMANENT} strips off its quoted clause. */
    static final Pattern PERMANENCE_REMINDER = Pattern.compile(
        "(?i)\\s*\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\)\\s*$"
    );
    /**
     * "It/They gains +N power and "[ability]" (This effect does not end at the end of the turn.)"
     * — Ellone 27-020R, which hands the chosen Forward two permanent halves in one sentence.
     *
     * <p>Separate from {@link #FOLLOWUP_GAINS_QUOTED_ABILITY_PERMANENT} because the reminder sits
     * somewhere else: Lich prints it <em>inside</em> the quotation, so that pattern's {@code quoted}
     * carries it and the caller strips it back off. Here it sits outside, governing both halves at
     * once, so it is matched in place and {@code quoted} is already the bare clause.
     *
     * <p>{@code quoted} excludes {@code "} so the quotation cannot run past its own closing mark and
     * swallow the reminder that follows it — without that the permanence would parse as part of the
     * granted ability and the power half would be handed out for the turn only.
     *
     * <p>Anchored at both ends against the whole followup, so a match proves there is no trailing
     * sentence left over. Callers strip the restriction sentences first, as
     * {@link ActionResolverChoose#isMustAttackAndMustBlockGrant} does: this card's followup ends with "You
     * can only use this ability during your turn." and never breaks on ". ", so that sentence rides
     * along in the followup rather than splitting off into a secondary.
     */
    static final Pattern FOLLOWUP_GAINS_POWER_AND_QUOTED_ABILITY_PERMANENT = Pattern.compile(
        "(?i)^(?:it|they)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+power\\s+and\\s+\"(?<quoted>[^\"]+)\"" +
        "\\s*\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\)[.!]?\\s*$"
    );
    /**
     * "Deal them a total amount of damage equal to &lt;per&gt; multiplied by each &lt;what&gt;, split
     * as you wish among the chosen Forwards[ (damage must be in increments of 1000)]." — 15-012H
     * Faris, 29-103H Setzer. {@code what} is read by {@code multipliedDamageCount}.
     */
    static final Pattern FOLLOWUP_TOTAL_DAMAGE_MULTIPLIED_SPLIT = Pattern.compile(
        "(?i)^Deal\\s+them\\s+a\\s+total\\s+amount\\s+of\\s+damage\\s+equal\\s+to\\s+(?<per>\\d+)\\s+multiplied\\s+by\\s+"
            + "each\\s+(?<what>[^,]+?),\\s+split\\s+as\\s+you\\s+wish\\s+among\\s+the\\s+chosen\\s+Forwards"
            + "(?:\\s*\\(damage\\s+must\\s+be\\s+in\\s+increments\\s+of\\s+1000\\))?[.!]?$"
    );
    /** "Forward of cost N or less|more you control" — a {@code FOLLOWUP_TOTAL_DAMAGE_MULTIPLIED_SPLIT} count. */
    static final Pattern MULTIPLIED_BY_EACH_OWN_FORWARD_COST = Pattern.compile(
        "(?i)^Forward\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+(?<cmp>less|more)\\s+you\\s+control$"
    );
    /**
     * "&lt;Name&gt; and it gain "This Forward cannot be chosen by your opponent's &lt;scope&gt;." until
     * the end of your opponent's turn" — 28-072L Rydia, the source and the chosen Forward together.
     */
    static final Pattern FOLLOWUP_SELF_AND_IT_GAIN_CANNOT_BE_CHOSEN = Pattern.compile(
        "(?i)^(?<name>.+?)\\s+and\\s+it\\s+gain\\s+\"This\\s+(?:Forward|Character)\\s+cannot\\s+be\\s+chosen\\s+by\\s+"
            + "your\\s+opponent's\\s+(?<scope>Summons(?:\\s+or\\s+abilities)?|abilities)\\.?\"\\s+"
            + "until\\s+the\\s+end\\s+of\\s+your\\s+opponent's\\s+turn[.!]?$"
    );
    /**
     * "It gains +N power[, &lt;keywords&gt;]. (This effect does not end at the end of the turn.)" —
     * the whole of a choose followup (28-060R Angeal). Anchored at both ends: nothing may follow the
     * reminder.
     */
    static final Pattern FOLLOWUP_GAINS_POWER_PERMANENT = Pattern.compile(
        "(?i)^(?:it|they)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+power"
            + "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)[.!]?"
            + "\\s*\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\)[.!]?\\s*$"
    );
    /**
     * "[Until the end of the turn, ]it gains +N power[, &lt;keywords&gt;] and "&lt;grant&gt;"[ until
     * the end of the turn]." opening a choose followup — two grants in one sentence, turn-scoped by
     * one of the two phrases (13-050R Mid, 14-029R Shivalry, 11-066C Antlion). Keywords alone, in
     * {@code only}, may stand for the power ahead of a quoted trigger (13-090L Ovelia). The power boost
     * patterns find() the front of it and dropped the quotation; the choose chain rewrites it as
     * two sentences instead. {@code rest} is whatever follows the sentence.
     */
    static final Pattern FOLLOWUP_GAINS_POWER_AND_QUOTED_UNTIL_EOT = Pattern.compile(
        "(?is)^(?<lead>Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?(?<subject>(?:it|they)\\s+gains?)\\s+"
            + "(?:\\+(?<amount>\\d+)\\s+power(?<traits>(?:,\\s*(?:Haste|First\\s+Strike|Brave))*)"
            + "|(?<only>(?:Haste|First\\s+Strike|Brave)(?:,\\s*(?:Haste|First\\s+Strike|Brave))*)(?=,?\\s+and\\s+\"When\\b)),?\\s+and\\s+"
            + "(?<quoted>\"[^\"]+\")(?<trail>\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?[.!]?(?<rest>(?:\\s+.*)?)$"
    );
    /**
     * A choose followup's later sentence that opens on the chosen card: as its subject ("It gains
     * …", "Until the end of the turn, it also becomes …"), as the object of the verb ("Deal it 9000
     * damage."), or as "the next damage dealt to it". Read by {@code secondaryOnChosen}; "it" deeper
     * in a sentence is usually a card the sentence found itself ("search for 1 Summon and add it").
     */
    static final Pattern SECONDARY_OPENS_ON_CHOSEN = Pattern.compile(
        "(?i)^(?:(?:Until\\s+the\\s+end\\s+of\\s+the\\s+turn|During\\s+this\\s+turn),\\s+)?"
            + "(?:(?:it|they)\\b|(?:deal|dull|freeze|break|activate|return|put|remove)\\s+(?:it|them)\\b"
            + "|the\\s+next\\s+damage\\s+dealt\\s+to\\s+(?:it|them)\\b)"
    );
    /**
     * The opening of a granted trigger that says "damaged by the grantee" the long way: "When a
     * Forward opponent controls is put from the field into the Break Zone on the same turn that the
     * chosen Forward has dealt it damage, …" (14-029R Shivalry). {@code quotedGrantUntilEot} rewrites
     * it as "When &lt;subject&gt; damaged by this Forward is put … on the same turn, …", the wording
     * of the damaged-card Break Zone trigger (15-066C Galuf).
     */
    static final Pattern QUOTED_SAME_TURN_CHOSEN_DEALT_IT_DAMAGE = Pattern.compile(
        "(?i)^When\\s+(?<subject>.+?)\\s+is\\s+put\\s+from\\s+the\\s+field\\s+into\\s+the\\s+Break\\s+Zone\\s+"
            + "on\\s+the\\s+same\\s+turn\\s+that\\s+the\\s+chosen\\s+Forward\\s+has\\s+dealt\\s+it\\s+damage,\\s+"
    );
    /** A granted quotation that is a triggered ability: "When this Forward attacks, …", "At the end of …". */
    static final Pattern QUOTED_TRIGGER_OPENING = Pattern.compile("(?i)^(?:When|Whenever|At\\s+the)\\b");
    /** A sentence that finds a card of its own, so its "it" is not the chosen one. */
    static final Pattern SENTENCE_FINDS_A_CARD = Pattern.compile(
        "(?i)\\b(?:choose|chooses|select|selects|search|reveal|reveals|look\\s+at)\\b"
    );
    /** Matches "Negate all [the] damage dealt to it/them." — removes all existing damage immediately. */
    static final Pattern FOLLOWUP_NEGATE_DAMAGE = Pattern.compile(
        "(?i)Negate\\s+all\\s+(?:the\\s+)?damage\\s+dealt\\s+to\\s+(?:it|them)\\.?"
    );
    /**
     * Matches "Activate it/them and negate all [the] damage dealt to it/them."
     * Checked before {@link #FOLLOWUP_ACTIVATE} to prevent the simpler pattern from
     * consuming only the "Activate it" prefix.
     */
    static final Pattern FOLLOWUP_ACTIVATE_AND_NEGATE_DAMAGE = Pattern.compile(
        "(?i)Activate\\s+(?:it|them)\\s+and\\s+negate\\s+all\\s+(?:the\\s+)?damage\\s+dealt\\s+to\\s+(?:it|them)\\.?"
    );
    /**
     * Matches "Activate it. It loses all its abilities and also becomes a Forward with N power.
     * (This effect does not end at the end of the turn.)" — 17-128L Maria, the corpus's only
     * printing of the three-part promotion.
     *
     * <p>Read off the <em>whole</em> followup rather than the primary half, as
     * {@link #FOLLOWUP_ELEMENT_BECOMES} is: the ". " split leaves "Activate it" as the primary and
     * strands the sentence carrying the real effect in the secondary, where nothing claims it and
     * the description reads "Activate + ?". Anchored end to end, with only the permanence reminder
     * allowed to trail, so a match proves there is no separate secondary to run — and checked
     * ahead of {@link #FOLLOWUP_ACTIVATE}, whose unanchored pattern is this sentence's prefix.
     *
     * <p>Group: {@code power} — the power the chosen card takes on as a Forward.
     */
    static final Pattern FOLLOWUP_ACTIVATE_LOSE_ABILITIES_BECOME_FORWARD_PERMANENT = Pattern.compile(
        "(?i)^Activate\\s+(?:it|them)[.!]\\s+(?:It|They)\\s+loses?\\s+all\\s+(?:its|their)\\s+abilities" +
        "\\s+and\\s+also\\s+becomes?\\s+a\\s+Forward\\s+with\\s+(?<power>\\d+)\\s+power[.!]?\\s*" +
        "(?:\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\)[.!]?)?\\s*$"
    );

    // ---- Gain-control followup patterns -----------------------------------------------
    /**
     * "Activate it/them and gain control of it/them until the end of the turn."
     * Checked before {@link #FOLLOWUP_ACTIVATE} and {@link #FOLLOWUP_GAIN_CONTROL_EOT}
     * to avoid partial matches on the "Activate" or plain "gain control" prefixes.
     */
    static final Pattern FOLLOWUP_ACTIVATE_AND_GAIN_CONTROL_EOT = Pattern.compile(
        "(?i)Activate\\s+(?:it|them)\\s+and\\s+(?:you\\s+)?gain\\s+control\\s+of\\s+(?:it|them)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?"
    );
    /**
     * "gain control of it/them for as long as [card] is on the field."
     * Checked before {@link #FOLLOWUP_GAIN_CONTROL} to avoid the shorter pattern matching first.
     * Group {@code condCard} captures the card name that must remain on the field.
     */
    static final Pattern FOLLOWUP_GAIN_CONTROL_WHILE_CARD = Pattern.compile(
        "(?i)(?:you\\s+)?gain\\s+control\\s+of\\s+(?:it|them)" +
        "\\s+for\\s+as\\s+long\\s+as\\s+(?<condCard>.+?)\\s+is\\s+on\\s+the\\s+field\\.?"
    );
    /** "gain control of it/them until the end of the turn." */
    static final Pattern FOLLOWUP_GAIN_CONTROL_EOT = Pattern.compile(
        "(?i)(?:you\\s+)?gain\\s+control\\s+of\\s+(?:it|them)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?"
    );
    /** "you gain control of it/them." — permanent, no duration qualifier. */
    static final Pattern FOLLOWUP_GAIN_CONTROL = Pattern.compile(
        "(?i)(?:you\\s+)?gain\\s+control\\s+of\\s+(?:it|them)\\.?"
    );
    /**
     * Standalone: "Your opponent gains control of [CardName]." — permanent control transfer of
     * the source card itself, away from its own controller, to their opponent (e.g. Leon). The
     * reverse direction of {@link #FOLLOWUP_GAIN_CONTROL}, which is always the ability user
     * gaining control of a chosen target.
     */
    static final Pattern STANDALONE_OPPONENT_GAINS_CONTROL = Pattern.compile(
        "(?i)^Your\\s+opponent\\s+gains?\\s+control\\s+of\\s+(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\.?\\s*$"
    );

    // ---- Cannot-be-chosen followup patterns -----------------------------------------
    /**
     * "It/They gains 'This Forward/Character cannot be chosen by your opponent's [Summons/abilities].'
     * until [the end of the turn | the beginning of your next turn]."  The grant form is
     * semantically identical to a direct shield of the same duration.
     * Checked first so the simpler cannot-be-chosen patterns do not match inside the quoted text.
     * Group {@code scope} captures the scope string.
     *
     * <p>Group {@code nextTurn} is non-null for the longer duration — 14-126C Aerith, the corpus's
     * only card granting this in quoted form. The difference is not cosmetic: an end-of-turn shield
     * granted on your own turn expires before the opponent has a turn in which to choose anything,
     * so reading Aerith's as end-of-turn would make the option she offers do nothing at all.
     */
    static final Pattern FOLLOWUP_GAINS_CANNOT_BE_CHOSEN = Pattern.compile(
        "(?i)(?:it|they)\\s+gains?\\s+['\"]This\\s+(?:Forward|Character)\\s+cannot\\s+be\\s+chosen" +
        "\\s+by\\s+your\\s+opponent's\\s+(?<scope>Summons?(?:\\s+or\\s+abilities)?|abilities)\\.?['\"]" +
        "\\s+until\\s+(?:(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn" +
        "|(?<nextTurn>the\\s+beginning\\s+of\\s+your\\s+next\\s+turn))\\.?"
    );

    // =========================================================================================
    // Cannot-be-chosen and cannot-be-broken protections
    // =========================================================================================
    /**
     * "[Cardname] and it gain '[quote]' until the end of your opponent's turn."
     * Rydia-style: source card and chosen target both receive the quoted ability until opponent's EOT.
     */
    static final Pattern FOLLOWUP_SELF_AND_TARGET_GAIN_QUOTE_UNTIL_OPP_TURN = Pattern.compile(
        "(?i)\\S.*?\\s+and\\s+it\\s+gains?\\s+['\"].+?['\"]\\s+until\\s+the\\s+end\\s+of\\s+your\\s+opponent.s\\s+turn[.!]?"
    );
    /** "The next time you use its special ability this turn, you can do so without paying 《S》."
     *  17-002L Edgar: waives the 《S》 alone of the chosen Forward's next special this turn. Anchored,
     *  and 《S》 only — the waiver it resolves to touches nothing else. */
    static final Pattern FOLLOWUP_TARGET_NEXT_SPECIAL_FREE = Pattern.compile(
        "(?i)^The\\s+next\\s+time\\s+you\\s+use\\s+its\\s+special\\s+ability\\s+this\\s+turn,\\s+" +
        "you\\s+can\\s+do\\s+so\\s+without\\s+paying\\s+《S》[.!]?$"
    );
    /** "During this turn, you can cast it at any time you could normally cast it as long as you have
     *  no cards in hand."  Minwu (FFBE)-style: allows instant-casting the chosen BZ card this turn. */
    static final Pattern FOLLOWUP_CAST_IT_FROM_BZ_ANYTIME_NO_HAND = Pattern.compile(
        "(?i)^During\\s+this\\s+turn,\\s+you\\s+can\\s+cast\\s+it\\s+at\\s+any\\s+time\\s+" +
        "you\\s+could\\s+normally\\s+cast\\s+it\\s+as\\s+long\\s+as\\s+you\\s+have\\s+no\\s+cards\\s+in\\s+hand[.!]?$"
    );
    /**
     * "It/They cannot be chosen by your opponent's Summons or abilities [this turn]."
     * More specific than the Summons-only and abilities-only forms; checked first.
     */
    static final Pattern FOLLOWUP_CANNOT_BE_CHOSEN_BOTH = Pattern.compile(
        "(?i)(?:it|they)\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+" +
        "Summons?\\s+or\\s+abilities\\.?"
    );
    /** "It/They cannot be chosen by your opponent's Summons [this turn]." */
    static final Pattern FOLLOWUP_CANNOT_BE_CHOSEN_SUMMONS = Pattern.compile(
        "(?i)(?:it|they)\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+Summons?\\.?"
    );
    /** "It/They cannot be chosen by your opponent's abilities [this turn]." */
    static final Pattern FOLLOWUP_CANNOT_BE_CHOSEN_ABILITIES = Pattern.compile(
        "(?i)(?:it|they)\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+abilities\\.?"
    );
    /**
     * "[During this turn,] it/they cannot be returned to its/their owner's hand by your
     * opponent's Summons or abilities [this turn]." — EOT return-to-hand protection for the
     * chosen target(s), enforced via {@link CardData.Trait#CANNOT_BE_RETURNED_TO_HAND_BY_OPP}.
     */
    static final Pattern FOLLOWUP_CANNOT_BE_RETURNED_TO_HAND = Pattern.compile(
        "(?i)(?:During\\s+this\\s+turn,\\s+)?(?:it|they)\\s+cannot\\s+be\\s+returned\\s+to\\s+" +
        "(?:its|their)\\s+owner's\\s+hand\\s+by\\s+(?:your\\s+)?opponent's\\s+" +
        "(?:Summons?(?:\\s+or\\s+abilities)?|abilities)\\.?"
    );
    /**
     * "[During this turn,] it/they cannot become dull by your opponent's Summons or abilities
     * [this turn]." — Black Mage 4-079C, the chosen-target form of the sentence Guy 1-097H and
     * friends print about themselves.  Enforced through {@link CardData.Trait#CANNOT_BE_DULLED_BY_OPP},
     * the trait the printed wording already grants permanently, so the dulling paths need nothing new.
     *
     * <p>Written alongside {@link #FOLLOWUP_CANNOT_BE_RETURNED_TO_HAND} because the two sentences
     * are the same shape. It cannot be confused with {@link #FOLLOWUP_DULL}, which wants the verb
     * ("dull it"), not the adjective this one ends on.
     */
    static final Pattern FOLLOWUP_CANNOT_BECOME_DULL_BY_OPP = Pattern.compile(
        "(?i)(?:During\\s+this\\s+turn,\\s+)?(?:it|they)\\s+cannot\\s+become\\s+dull\\s+by\\s+" +
        "(?:your\\s+)?opponent's\\s+(?:Summons?(?:\\s+or\\s+abilities)?|abilities)\\.?"
    );
    /**
     * "During this turn, if a Character enters the field by your opponent's Summons or abilities,
     * remove it from the game instead." — Alhanalem 18-018R.
     *
     * <p>A replacement effect, not a removal: the Character never arrives, so its
     * "enters the field" ability never fires either. What decides whether it bites is who owns the
     * Summon or ability doing the playing, not whose field the card was headed for — which is how
     * the sentence is worded, and it matters for an effect that plays a Character onto the other
     * side.
     */
    static final Pattern STANDALONE_OPP_FIELD_ENTRY_RFG_INSTEAD = Pattern.compile(
        "(?i)^During\\s+this\\s+turn,\\s+if\\s+a\\s+Character\\s+enters\\s+the\\s+field\\s+by\\s+" +
        "your\\s+opponent's\\s+Summons?\\s+or\\s+abilities,\\s+remove\\s+it\\s+from\\s+the\\s+game\\s+instead[.!]?$"
    );
    /** "It gains 'This Character/Forward/Monster cannot be broken.' until the end of the turn." Also matches the leading-Until form: "Until the end of the turn, it gains '...'." */
    static final Pattern FOLLOWUP_CANNOT_BE_BROKEN = Pattern.compile(
        "(?i)(?:Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+)?" +
        "(?:it|they)\\s+gains?\\s+['\"]This\\s+(?:Forward|Character|Monster)\\s+cannot\\s+be\\s+broken\\.?['\"]" +
        "(?:\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?)?"
    );
    /** "It cannot be broken this turn." */
    static final Pattern FOLLOWUP_CANNOT_BE_BROKEN_SIMPLE = Pattern.compile(
        "(?i)(?:it|they)\\s+cannot\\s+be\\s+broken\\s+this\\s+turn\\.?"
    );
    /** "During this turn, it cannot be broken by opposing Summons or abilities that don't deal damage." */
    static final Pattern FOLLOWUP_CANNOT_BE_BROKEN_BY_NON_DMG = Pattern.compile(
        "(?i)(?:During\\s+this\\s+turn,\\s+)?(?:it|they)\\s+cannot\\s+be\\s+broken\\s+by\\s+" +
        "(?:opposing|your\\s+opponent's)\\s+Summons\\s+or\\s+abilities\\s+that\\s+don'?t\\s+deal\\s+damage\\.?"
    );
    /**
     * "If it is put from the field into the Break Zone this turn, remove it from the game
     * instead." (Jet Bahamut-style) — marks the chosen target for redirect-to-RFG for the rest
     * of the turn, regardless of what later effect breaks it.
     */
    /**
     * A Choose ability ending in the remove-instead rider — "&lt;head&gt;. If it is put from the field
     * into the Break Zone this turn, remove it from the game instead." (the Bahamut cycle, 17-015H
     * Jet Bahamut, 19-004R Kukki-Chebukki). Group {@code head}: everything before the rider.
     */
    static final Pattern CHOOSE_THEN_RFG_INSTEAD_RIDER = Pattern.compile(
        "(?is)^(?<head>.+?[.!])\\s+If\\s+(?:it|they)\\s+(?:is|are)\\s+put\\s+from\\s+the\\s+field\\s+into\\s+the\\s+" +
        "Break\\s+Zone\\s+this\\s+turn,\\s+remove\\s+(?:it|them)\\s+from\\s+the\\s+game\\s+instead[.!]?\\s*$"
    );
    /** The joint of "Dull it and it gains "&lt;quoted ability&gt;"" (21-009C Warrior); group 1 is the dull. */
    static final Pattern DULL_IT_AND_IT_GAINS_QUOTED = Pattern.compile(
        "(?<=\\. )(Dull\\s+it)\\s+and\\s+it\\s+gains\\s+\"");
    static final Pattern FOLLOWUP_IF_PUT_TO_BZ_THIS_TURN_RFG_INSTEAD = Pattern.compile(
        "(?i)If\\s+(?:it|they)\\s+(?:is|are)\\s+put\\s+from\\s+the\\s+field\\s+into\\s+the\\s+Break\\s+Zone\\s+this\\s+turn,\\s+" +
        "remove\\s+(?:it|them)\\s+from\\s+the\\s+game\\s+instead\\.?"
    );
    /**
     * "&lt;choose + primary&gt;. When it is put from the field into the Break Zone this turn,
     * &lt;effect&gt;." — a delayed trigger placed on the chosen target, firing for the player who
     * resolved the ability whenever that Forward later leaves the field for the Break Zone, by
     * combat or by any effect.
     *
     * <p>The whole family: 15-014H Brynhildr and 20-062R Ritz draw, 1-192S Cid Raines makes the
     * opponent discard, 1-211S Rygdea dulls a Forward, 20-130L Zenos offers a choice of two, and
     * 2-092C Phantasmal Harlequin breaks every copy of itself. The delayed half was a draw and
     * nothing else until this was widened, which is why four of those six ran their consequence
     * immediately or lost it altogether.
     *
     * <p>{@code head} is greedy so it runs up to the <em>last</em> occurrence of the trigger
     * clause, keeping the whole "Choose … . &lt;primary&gt;." prefix intact for the normal parser.
     * Groups: {@code head} — the choose-and-act text; {@code delayed} — what happens when the
     * marked card goes, dispatched back through {@link ActionResolver#parse}.
     *
     * <p>11-044H Warrior of Light states the turn first and names the card: "During this turn, when
     * that Forward is put from the field into the Break Zone, …". A use restriction printed behind
     * the clause is not part of what is delayed.
     */
    static final Pattern CHOOSE_THEN_WHEN_PUT_TO_BZ_EFFECT = Pattern.compile(
        "(?is)^(?<head>.+)\\s+(?:When\\s+(?:it|they)\\s+(?:is|are)\\s+put\\s+from\\s+the\\s+field\\s+" +
        "into\\s+the\\s+Break\\s+Zone\\s+this\\s+turn" +
        "|During\\s+this\\s+turn,\\s+when\\s+(?:it|that\\s+(?:Forward|Character|Monster|Backup))\\s+is\\s+put\\s+" +
        "from\\s+the\\s+field\\s+into\\s+the\\s+Break\\s+Zone)" +
        ",\\s+(?<delayed>.+?)[.!]?(?:\\s+You\\s+can\\s+only\\s+use\\s+this\\s+ability\\b[^.]*\\.?)?$"
    );
    /** Standalone: "[CardName] gains '[...] cannot be broken.' until end of turn." */
    static final Pattern STANDALONE_SELF_SHIELD_CANNOT_BE_BROKEN = Pattern.compile(
        "(?i)(?<subject>.+?)\\s+gains?\\s+['\"][^'\"]*?cannot\\s+be\\s+broken\\.?['\"]" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?"
    );
    /**
     * Standalone: "[CardName] gains '[...] cannot be broken.' until the end of your opponent's
     * turn." — 29-058R Ardyn, the one printing whose self-shield outlasts the turn it was made on.
     *
     * <p>Its own pattern rather than a widened {@link #STANDALONE_SELF_SHIELD_CANNOT_BE_BROKEN}:
     * the two expire at different boundaries, so the parser has to be able to tell them apart.
     * Neither shadows the other — that one's duration clause stops at "end of the turn" and
     * cannot reach across "your opponent's".
     */
    static final Pattern STANDALONE_SELF_SHIELD_CANNOT_BE_BROKEN_OPP_TURN = Pattern.compile(
        "(?i)(?<subject>.+?)\\s+gains?\\s+['\"][^'\"]*?cannot\\s+be\\s+broken\\.?['\"]" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+your\\s+opponent's\\s+turn\\.?"
    );
    /** Standalone: "[CardName] cannot be broken this turn." — bare form without 'gains' quoting. */
    static final Pattern STANDALONE_SELF_SHIELD_CANNOT_BE_BROKEN_SIMPLE = Pattern.compile(
        "(?i)(?<subject>.+?)\\s+cannot\\s+be\\s+broken\\s+this\\s+turn\\.?"
    );
    /**
     * Standalone: "[CardName] gains "[CardName] cannot be broken by opposing Summons or abilities
     * that don't deal damage." until the end of the turn." — self-shield limited to non-damage
     * breaks (Maat-style), the quoted-gains form of {@link #FOLLOWUP_CANNOT_BE_BROKEN_BY_NON_DMG}.
     */
    static final Pattern STANDALONE_SELF_SHIELD_CANNOT_BE_BROKEN_BY_NON_DMG = Pattern.compile(
        "(?i)(?<subject>.+?)\\s+gains?\\s+['\"].+?\\s+cannot\\s+be\\s+broken\\s+by\\s+" +
        "(?:opposing|your\\s+opponent's)\\s+Summons\\s+or\\s+abilities\\s+that\\s+don'?t\\s+deal\\s+damage\\.?['\"]" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?"
    );
    /**
     * Standalone: "Dull [CardName]." — dulls the source card with no other effect.
     * Must be tried after {@link #STANDALONE_SELF_DULL_AND_SHIELD_CANNOT_BE_BROKEN} so the
     * compound case is not shadowed.
     */
    /**
     * Matches the imperative "dull N active [filter] you control" — the self-dull <em>price</em> in
     * front of "When you do so, …" on 29-050C Chocobo, 12-033R Snow, 26-064R Ignis and six others.
     *
     * <p>Anchored over the whole clause with {\\code ^…$} so it claims only this bare imperative.
     * {\\link ActionResolver#tryParseWhenYouDoSoSequence} hands it exactly that: the primary half,
     * already split off the "When you do so" followup.
     *
     * <p>Groups: {\\code count} — how many to dull; {\\code filter} — the target phrase
     * ("Wind Forward", "Category XIII Forward", "Fire Backups"), passed through to the choose
     * chain rather than decoded here.
     */
    static final Pattern DULL_N_ACTIVE_YOU_CONTROL = Pattern.compile(
        "(?i)^\\s*dull\\s+(?<count>\\d+)\\s+active\\s+(?<filter>.+?)\\s+you\\s+control[.!]?\\s*$"
    );
    static final Pattern STANDALONE_SELF_DULL = Pattern.compile(
        "(?i)^dull\\s+(?<subject>.+?)\\.?\\s*$"
    );
    /**
     * Compound: "Dull [CardName]. [CardName] gains '[...] cannot be broken.' until end of turn."
     * Must be tried before the plain {@link #STANDALONE_SELF_SHIELD_CANNOT_BE_BROKEN} matcher so
     * the dull step is not silently dropped.
     */
    static final Pattern STANDALONE_SELF_DULL_AND_SHIELD_CANNOT_BE_BROKEN = Pattern.compile(
        "(?i)Dull\\s+(?<subject>.+?)\\.\\s+.+?\\s+gains?\\s+['\"][^'\"]*?cannot\\s+be\\s+broken\\.?['\"]" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?"
    );
    /**
     * Standalone: every Forward its controller has gets a cannot-be-broken shield for the turn,
     * in either of the two wordings printed for that one effect.
     *
     * <p>The quoted-grant arm — "All the Forwards you control gain 'This Forward cannot be broken.'
     * until the end of the turn." — is 12-122L Regis and 16-127L Warrior of Light. 5-022C Parivir
     * prints the same sweep flat: no quoted ability to hand out, and the duration stated as "this
     * turn" at the end rather than as "until the end of the turn". Both arms mean the shield the
     * parser already applies with {@code shieldAllOwnForwards()}, so the second is a wording and
     * not a mechanism.
     *
     * <p>The flat arm ends on sentence punctuation or end of input; the quoted arm does not need
     * to, because its own duration clause terminates it. Scanning with {@code find()}, an open
     * tail there would read a narrower printed restriction — "... cannot be broken this turn by
     * opposing Summons" — as an unqualified shield, which is stronger than the card. No printing
     * says that today; the arm is written so that one could not be misread if it did.
     *
     * <p>Not extended to "all the Forwards <em>opponent</em> controls": no card prints it, and the
     * primitive behind this parser only ever shields the resolving player's side.
     */
    static final Pattern STANDALONE_ALL_FORWARDS_SHIELD_CANNOT_BE_BROKEN = Pattern.compile(
        "(?i)All\\s+(?:the\\s+)?Forwards?\\s+you\\s+control\\s+" +
        "(?:gains?\\s+['\"][^'\"]*?cannot\\s+be\\s+broken\\.?['\"]" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?" +
        "|cannot\\s+be\\s+broken\\s+this\\s+turn(?:[.!]|$))"
    );

    // =========================================================================================
    // Ability-damage nullification; self protections
    // =========================================================================================
    /**
     * "During this turn, if a Forward you control is dealt damage by a Summon[ or an ability],
     *  the damage becomes 0 instead."
     *
     * <p>The trailing clause is optional because the two printings differ by it and mean different
     * things: B-047 Leviathan stops Summons and abilities alike, 6-125R Leviathan stops Summons
     * only. Group {@code abilities} says which was printed, and the parser picks the matching
     * shield — reading them the same way would have the older card blanking damage it does not
     * mention.
     */
    static final Pattern ALL_OWN_FORWARDS_NULLIFY_ABILITY_DAMAGE_PATTERN = Pattern.compile(
        "(?i)During\\s+this\\s+turn,?\\s+if\\s+(?:a\\s+)?Forwards?\\s+you\\s+control\\s+(?:is|are)\\s+dealt\\s+damage" +
        "\\s+by\\s+(?:a\\s+)?Summons?(?<abilities>\\s+or\\s+an?\\s+abilit(?:y|ies))?,?" +
        "\\s+the\\s+damage\\s+becomes?\\s+0\\s+instead[.!]?"
    );
    /**
     * Doublecast (Yuna): "When you cast a Summon this turn, you may cast 1 Summon from your hand
     * with a cost inferior to that of the Summon you cast without paying its cost." — turn-long
     * field effect; the free-cast threshold follows the printed cost of the last Summon cast.
     */
    static final Pattern DOUBLECAST_FREE_SUMMONS_PATTERN = Pattern.compile(
        "(?i)When\\s+you\\s+cast\\s+a\\s+Summon\\s+this\\s+turn,?\\s+you\\s+may\\s+cast\\s+1\\s+Summon\\s+" +
        "from\\s+your\\s+hand\\s+with\\s+a\\s+cost\\s+inferior\\s+to\\s+that\\s+of\\s+the\\s+Summon\\s+" +
        "you\\s+cast\\s+without\\s+paying\\s+its\\s+cost[.!]?"
    );
    /**
     * "During this turn, if a Job [X] or Card Name [Y] you control is dealt damage by a Summon
     *  or an ability, the damage becomes 0 instead." — job/card-name-filtered variant of
     * {@link #ALL_OWN_FORWARDS_NULLIFY_ABILITY_DAMAGE_PATTERN}.
     */
    static final Pattern OWN_JOB_OR_NAME_NULLIFY_ABILITY_DAMAGE_PATTERN = Pattern.compile(
        "(?i)During\\s+this\\s+turn,?\\s+if\\s+a\\s+Job\\s+(?<job>.+?)\\s+or\\s+(?:a\\s+)?Card\\s+Name\\s+(?<cardname>.+?)" +
        "\\s+you\\s+control\\s+(?:is|are)\\s+dealt\\s+damage" +
        "\\s+by\\s+(?:a\\s+)?Summons?\\s+or\\s+an?\\s+abilit(?:y|ies),?\\s+the\\s+damage\\s+becomes?\\s+0\\s+instead[.!]?"
    );
    /**
     * "[Self] gains his/her action abilities until the end of the turn." — Gogo 9-107C, borrowing
     * the action abilities of a Forward the opponent controls.
     *
     * <p>Group {@code name} is checked against the source card by the parser: the sentence names
     * the borrower, and a printing that named someone else would be a different effect.
     */
    static final Pattern FOLLOWUP_SOURCE_GAINS_TARGET_ACTION_ABILITIES = Pattern.compile(
        "(?i)(?<name>[^.,]+?)\\s+gains?\\s+(?:his/her|his|her|their|its)\\s+action\\s+abilities" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * "It gains 'When this Forward is dealt damage, break this Forward.' until the end of the
     * turn." — Vallaide 22-020R, and the same sentence inside Hades 16-079H's attack trigger.
     *
     * <p>Kept apart from {@link #FOLLOWUP_GAINS_BREAKTOUCH_BATTLE} below rather than folded into
     * one pattern: the two quotations differ by which side of the damage they watch, and reading
     * one as the other would break the wrong Forward.
     */
    static final Pattern FOLLOWUP_GAINS_BREAK_WHEN_DEALT_DAMAGE = Pattern.compile(
        "(?i)(?:it|they)\\s+gains?\\s+['\"]When\\s+this\\s+Forward\\s+is\\s+dealt\\s+damage,\\s+" +
        "break\\s+this\\s+Forward\\.?['\"]\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?"
    );
    /** "It gains 'When this Forward deals battle damage to a Forward, break that Forward.' until the end of the turn." */
    static final Pattern FOLLOWUP_GAINS_BREAKTOUCH_BATTLE = Pattern.compile(
        "(?i)(?:it|they)\\s+gains?\\s+['\"]When\\s+this\\s+Forward\\s+deals\\s+battle\\s+damage\\s+to\\s+a\\s+Forward,\\s+break\\s+that\\s+Forward\\.?['\"]" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\.?"
    );

    // ---- Standalone cannot-be-chosen patterns ---------------------------------------
    /**
     * "Activate all [the] Forwards/Characters you control. They cannot be chosen by
     * [your opponent's] Summons [or abilities] [this turn]."
     * Without {@code opponent} (1-064R Aerith's Planet Protector) no player may choose them.
     * Registered before {@link #tryParseAllFieldEffect} to prevent the activate-all part
     * from consuming the text without the cannot-be-chosen clause.
     */
    static final Pattern STANDALONE_ACTIVATE_AND_CANNOT_BE_CHOSEN = Pattern.compile(
        "(?i)Activate\\s+all\\s+(?:the\\s+)?(?:Forwards?|Characters?)\\s+you\\s+control\\." +
        "\\s*They\\s+cannot\\s+be\\s+chosen\\s+by\\s+(?<opponent>your\\s+opponent's\\s+)?" +
        "(?<scope>Summons?(?:\\s+or\\s+abilities)?|abilities)\\s*(?:this\\s+turn)?\\s*\\.?"
    );
    /**
     * "This Forward/Character cannot be chosen by your opponent's Summons/abilities." — the whole
     * text, protecting the {@code source} card itself. Anchored end to end: inside a longer text the
     * sentence is a quotation handed to other cards (16-044L Wol's "The Forwards of cost 5 or more …
     * gain "This Forward …""), and reading it there shielded the source instead.
     */
    static final Pattern STANDALONE_SELF_CANNOT_BE_CHOSEN = Pattern.compile(
        "(?i)^This\\s+(?:Forward|Character)\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+" +
        "(?<scope>Summons?(?:\\s+or\\s+abilities)?|abilities)\\s*[.!]?$"
    );
    /**
     * "Until the end of the turn, [Self] and the Card Name X [and Card Name Y] you control gain "This
     * Character cannot be chosen by your opponent's …."" — 25-102C Rosa's Shell — or "… and the
     * Forwards of cost 3 you control gain …" (21-121L Warrior of Light's Ultimate Shield). Anchored
     * end to end, so a longer grant is left unread rather than read in part.
     * Groups: {@code self}; {@code names} (from the first name on, "Card Name" stripped) or
     * {@code type} and {@code cost}; {@code scope}.
     */
    static final Pattern UNTIL_EOT_SELF_AND_OTHERS_GAIN_CANNOT_BE_CHOSEN = Pattern.compile(
        "(?i)^Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+(?<self>(?:(?!\\s+and\\s+).)+?)\\s+and\\s+the\\s+" +
        "(?:Card\\s+Name\\s+(?<names>.+?)|(?<type>Forwards|Characters)\\s+of\\s+cost\\s+(?<cost>\\d+))" +
        "\\s+you\\s+control\\s+gain\\s+" +
        "\"This\\s+(?:Forward|Character)\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+" +
        "(?<scope>Summons?\\s+or\\s+abilities|Summons?|abilities)\\.?\"[.!]?\\s*$"
    );
    /**
     * "[Draw N card(s), ]all the Forwards/Characters you control [also] gain "This Forward/Character
     * cannot be chosen by your opponent's Summons/abilities." until the end of the turn." — 13-100R
     * Leviathan's gated sentence and 13-045R Dryad's upgrade, whose draw leads the same clause.
     * Anchored end to end: a find() inside it is how the quoted half was read as a self-shield.
     */
    static final Pattern ALL_OWN_GAIN_CANNOT_BE_CHOSEN_EOT = Pattern.compile(
        "(?i)^(?:Draw\\s+(?<draw>\\d+)\\s+cards?,\\s+)?all\\s+the\\s+(?<type>Forwards|Characters)\\s+you\\s+"
            + "control\\s+(?:also\\s+)?gain\\s+[\"']This\\s+(?:Forward|Character)\\s+cannot\\s+be\\s+chosen\\s+by\\s+"
            + "your\\s+opponent's\\s+(?<scope>Summons\\s+or\\s+abilities|Summons|abilities)\\.?[\"']\\s+until\\s+"
            + "the\\s+end\\s+of\\s+the\\s+turn[.!]?$"
    );
    /**
     * "[CardName] cannot be chosen by your opponent's Summons/abilities."
     * Only matches when {@code cardName} equals the {@code source} card's name.
     *
     * <p><b>Parentheses in the name class.</b> This is the first of the self-named family — the
     * patterns whose {@code name} group is the source card naming itself, and whose only right-hand
     * boundary is the literal that follows it ("cannot", "becomes", "is dealt"). The group has to
     * run right up to that literal, so a character it cannot cross kills the whole match rather
     * than truncating the capture: without {@code ()} in the class, "The Magus Sisters (XIV) cannot
     * be chosen …" matched nothing at all. 140 cards carry a parenthesised, disambiguated printing
     * name and 114 quote it in their own text, so every member of this family admits {@code ()}.
     *
     * <p>Widening is safe here specifically because each consumer re-checks the capture with
     * {@code equalsIgnoreCase(source.name())} (or anchors with {@code matches()}): the class is a
     * scanner, the equality check is the real filter, so a looser class cannot over-claim.
     * <b>That reasoning does not transfer</b> to the ~30 remaining name classes in this file and
     * {@code CardData} — job names, Counter names, "other than X" filters — which have no such
     * backstop and no parenthesised member in the corpus. Leave those narrow.
     */
    static final Pattern STANDALONE_NAMED_CANNOT_BE_CHOSEN = Pattern.compile(
        "(?i)(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+(?:your\\s+)?opponent's\\s+" +
        "(?<scope>Summons?(?:\\s+or\\s+abilities)?|abilities)\\s*\\.?"
    );
    /** What follows {@link #STANDALONE_NAMED_CANNOT_BE_CHOSEN} in 2-103H Kain's: the shield outlasts the turn. */
    static final Pattern UNTIL_YOUR_NEXT_TURN_BEGINS = Pattern.compile(
        "(?i)\\s*until\\s+the\\s+beginning\\s+of\\s+your\\s+next\\s+turn\\b"
    );
    /**
     * "During this turn, [Self] cannot be chosen by your opponent's Summons or abilities and the next
     * damage dealt to him becomes 0 instead." — 3-051R Eight's Phantom Rush. Anchored end to end:
     * {@link #STANDALONE_NAMED_CANNOT_BE_CHOSEN} stops at "abilities" and drops the damage. Group
     * {@code name}.
     */
    static final Pattern SELF_CANNOT_BE_CHOSEN_AND_NEXT_DAMAGE_ZERO = Pattern.compile(
        "(?i)^During\\s+this\\s+turn,\\s+(?<name>.+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+" +
        "Summons\\s+or\\s+abilities\\s+and\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+(?:him|her|it)\\s+" +
        "becomes\\s+0\\s+instead[.!]?$"
    );
    /**
     * "[Self] cannot be chosen by your opponent's abilities of Characters of cost N or less." — the
     * quoted grant Adel (VIII) 27-074H hands herself. Read with {@code matches()}, so the uncapped
     * {@link #STANDALONE_NAMED_CANNOT_BE_CHOSEN} cannot be what claims it. Groups {@code name},
     * {@code cost}.
     */
    static final Pattern NAMED_CANNOT_BE_CHOSEN_BY_CHEAP_CHARACTER_ABILITIES = Pattern.compile(
        "(?i)(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+" +
        "abilities\\s+of\\s+Characters\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+less\\s*\\.?"
    );
    /**
     * "[Self] cannot be chosen by your opponent's abilities of Characters with the named Job." —
     * Jack Garland 27-111L, whose Job is named as he enters the field. Anchored end to end, and
     * claimed ahead of {@link #STANDALONE_NAMED_CANNOT_BE_CHOSEN}, which would stop at "abilities"
     * and read a blanket shield. Summons are not Characters, so they are never covered. Group
     * {@code name}.
     */
    static final Pattern FA_SELF_CANNOT_BE_CHOSEN_BY_NAMED_JOB_ABILITIES = Pattern.compile(
        "(?i)^(?<name>.+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+abilities\\s+of\\s+" +
        "Characters\\s+with\\s+the\\s+named\\s+Job\\s*[.!]?$"
    );


    // =========================================================================================
    // Field abilities: protection from choice and removal
    // =========================================================================================
    /**
     * The standing field-ability spelling of the sentence above: "[Self] cannot be chosen by [your]
     * opponent's Summons/abilities." — 25 printings, from Zidane 1-071L to Yuna 27-107R.
     *
     * <p>Anchored end to end, where {@link #STANDALONE_NAMED_CANNOT_BE_CHOSEN} scans with
     * {@code find()}. That is the whole difference and it is load bearing: two printings continue
     * past the keyword with a qualifier that narrows the immunity — Bartz 18-047H's "…that share
     * its Element" and Jack Garland 27-111L's "…of Characters with the named Job" — and a scanning
     * matcher would stop at "abilities" and hand both of them a blanket immunity they do not have.
     * Bartz's is read by {@link #STANDALONE_NAMED_CANNOT_BE_CHOSEN_BY_OWN_ELEMENT} instead, and Jack
     * Garland's by {@link #FA_SELF_CANNOT_BE_CHOSEN_BY_NAMED_JOB_ABILITIES}.
     *
     * <p>Terra 1-046H is the one printing that omits "your", which is why the qualifier is optional
     * in both patterns.
     */
    static final Pattern FA_SELF_CANNOT_BE_CHOSEN_BY_OPP = Pattern.compile(
        "(?i)^(?<name>.+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+(?:your\\s+)?opponent's\\s+" +
        "(?<scope>Summons?\\s+or\\s+abilities|Summons?|abilities)\\s*[.!]?$"
    );
    /**
     * The same shield held to one player's turn, the window printed at either end as
     * {@code AutoAbilityTriggers.FA_DAMAGE_MODIFIER} allows: "During your turn, Folka cannot be chosen
     * by your opponent's Summons or abilities." (quoted behind Folka 22-104R's "Damage 3 --") and
     * "Capricious Thief cannot be chosen by your opponent's Summons or abilities during your
     * opponent's turn." (2-059C). The window lands in {@code turnpre} or {@code turnpost}. With
     * neither set this is {@link #FA_SELF_CANNOT_BE_CHOSEN_BY_OPP}'s sentence, which callers leave to
     * it.
     */
    static final Pattern FA_SELF_CANNOT_BE_CHOSEN_BY_OPP_IN_TURN = Pattern.compile(
        "(?i)^(?:During\\s+(?<turnpre>your\\s+opponent's|your)\\s+turn,\\s+)?" +
        "(?<name>.+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+(?:your\\s+)?opponent's\\s+" +
        "(?<scope>Summons?\\s+or\\s+abilities|Summons?|abilities)" +
        "(?:\\s+during\\s+(?<turnpost>your\\s+opponent's|your)\\s+turn)?\\s*[.!]?$"
    );
    /**
     * "[Self] gains "[Self] cannot be chosen by your opponent's abilities." until the end of your
     * opponent's turn." — the enters-the-field shield of 26-085L Vrtra and 26-103L Azdaja. Groups:
     * {@code name} the card gaining it, {@code inner} the card the quotation names, {@code scope}.
     */
    static final Pattern SELF_GAINS_CANNOT_BE_CHOSEN_UNTIL_OPP_TURN_END = Pattern.compile(
        "(?i)^(?<name>[^\"]+?)\\s+gains\\s+\"(?<inner>[^\"]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+" +
        "your\\s+opponent's\\s+(?<scope>Summons?\\s+or\\s+abilities|Summons?|abilities)\\s*[.!]?\"\\s+" +
        "until\\s+the\\s+end\\s+of\\s+your\\s+opponent's\\s+turn\\s*[.!]?$"
    );
    /**
     * The same shield with the duration in front and power beside it: "Until the end of your
     * opponent's turn, Yuffie gains +1000 power and "Yuffie cannot be chosen by your opponent's
     * Summons or abilities."" (18-050L). Groups as {@link #SELF_GAINS_CANNOT_BE_CHOSEN_UNTIL_OPP_TURN_END},
     * and {@code power}.
     */
    static final Pattern UNTIL_OPP_TURN_END_SELF_GAINS_POWER_AND_CANNOT_BE_CHOSEN = Pattern.compile(
        "(?i)^Until\\s+the\\s+end\\s+of\\s+your\\s+opponent's\\s+turn,\\s+(?<name>[^\"]+?)\\s+gains\\s+" +
        "\\+(?<power>\\d+)\\s+power\\s+and\\s+\"(?<inner>[^\"]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+" +
        "your\\s+opponent's\\s+(?<scope>Summons?\\s+or\\s+abilities|Summons?|abilities)\\s*[.!]?\"\\s*[.!]?$"
    );
    /**
     * "[Self] cannot be chosen by Summons or abilities." — the same standing shield with no player
     * named, so it binds whoever is choosing, the card's own controller included. The Scions of the
     * Seventh Dawn PR-150, the corpus's one field-ability printing of it.
     *
     * <p>Which is the whole point of the card: it cannot attack or block and only has to survive
     * until ten Job Scions are out, so an untargetable body its own side also cannot move is
     * exactly what it wants. Reading it as the opponent-scoped shield would be a real difference,
     * not a technicality — its controller would gain the ability to bounce or sacrifice it.
     *
     * <p>{@link #STANDALONE_NAMED_CANNOT_BE_CHOSEN_ANY_SUMMON} is the Summon-only member of the
     * same unqualified family and cannot serve here: its trailing lookahead requires the sentence
     * to end at "Summons", which is what stops it swallowing every longer text sharing that prefix.
     * This one is anchored end to end instead, so the two qualified wordings that continue past the
     * keyword — Bartz 18-047H's "…that share its Element" and Jack Garland 27-111L's "…of
     * Characters with the named Job" — cannot reach it either.
     *
     * <p>The negative lookahead is what keeps the two scopes apart: without it this would also
     * claim all 25 printings of the opponent-scoped sentence above and hand each of them a shield
     * against their own controller.
     */
    static final Pattern FA_SELF_CANNOT_BE_CHOSEN_BY_ANY = Pattern.compile(
        "(?i)^(?<name>.+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+(?!(?:your\\s+)?opponent'?s?\\b)" +
        "(?<scope>Summons?\\s+or\\s+abilities|Summons?|abilities)\\s*[.!]?$"
    );
    /**
     * "[CardName] cannot be chosen by Summons [during this turn]." — no "your opponent's" qualifier,
     * meaning the protection applies to Summons from either player.
     * Only matches when {@code cardName} equals the {@code source} card's name.
     *
     * <p>The trailing lookahead is what keeps this to the unqualified printing. Matching with
     * {@code find()}, the pattern used to end at "Summons" and ignore whatever qualified it, so it
     * claimed every longer sentence sharing that prefix and replaced the real effect with a blanket
     * any-Summon shield: Kam'lanaut 5-148H's "…or abilities that share its Element" became immunity
     * to all Summons, and Rubicante 2-023H's and Hein 10-129L's "Name 1 Element" effects were
     * swallowed whole, never reaching the parsers below that read them. Requiring the sentence to
     * end here sends each of those on to its own branch.
     */
    /**
     * Matches "[Self] cannot be chosen by a Summon or an ability this turn and gains [traits] until
     * the end of the turn." — 2-065L Balthier's Fires of War, the corpus's only printing of the
     * unqualified both-halves immunity.
     *
     * <p>"a Summon or an ability", not "your opponent's Summons or abilities": this binds both
     * players, so it seeds the symmetric shields rather than the opponent-scoped ones. Nothing else
     * in the family spells it that way, which is why it is read here rather than folded into
     * {@link #STANDALONE_NAMED_CANNOT_BE_CHOSEN}.
     *
     * <p>Groups: {@code name} — the card shielding itself; {@code traits} — the keywords it gains.
     */
    static final Pattern SELF_CANNOT_BE_CHOSEN_BY_ANY_AND_GAINS_TRAITS = Pattern.compile(
        "(?i)^(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+a\\s+Summon\\s+or\\s+an\\s+" +
        "ability\\s+this\\s+turn\\s+and\\s+gains?\\s+(?<traits>.+?)\\s+until\\s+(?:the\\s+)?end\\s+of\\s+" +
        "(?:the\\s+)?turn[.!]?$"
    );
    static final Pattern STANDALONE_NAMED_CANNOT_BE_CHOSEN_ANY_SUMMON = Pattern.compile(
        "(?i)(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+(?!your\\s)Summons?" +
        "(?:\\s+during\\s+this\\s+turn)?\\s*(?=[.!\"]|$)"
    );
    /**
     * "Name 1 Element. During this turn, [CardName] cannot be chosen by Summons or abilities of the named
     * Element and if [CardName] is dealt damage by a Summon or an ability of the named Element, the damage
     * becomes 0 instead." — targeting immunity AND damage nullification for the named element.
     */
    static final Pattern STANDALONE_NAME_ELEMENT_IMMUNE_AND_NULLIFY_DAMAGE = Pattern.compile(
        "(?i)Name\\s+1\\s+Element\\.\\s+During\\s+this\\s+turn,\\s+" +
        "(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+Summons?\\s+or\\s+abilities\\s+of\\s+the\\s+named\\s+Element" +
        "\\s+and\\s+if\\s+[A-Za-z''\\-\\s()]+?is\\s+dealt\\s+damage\\s+by\\s+a\\s+Summon\\s+or\\s+an\\s+ability\\s+of\\s+the\\s+named\\s+Element,\\s+" +
        "the\\s+damage\\s+becomes\\s+0\\s+instead\\s*\\.?"
    );
    /**
     * "Name 1 Element. [Self] gains "&lt;clause naming the Element&gt;." (This effect does not end
     * at the end of the turn.)" — 17-133S Scarmiglione, who names an Element on entering the field
     * and keeps a damage doubler against it for the rest of the game.
     *
     * <p>The quoted clause must contain "the named Element", which is what ties the two halves
     * together: without it there is nothing for the naming to feed, and the plain permanent-grant
     * parsers already own that sentence. The Element is substituted into the clause when the
     * ability resolves, so what is granted is ordinary field-ability text that the existing
     * readers understand — no store of "which Element did this card name" is needed.
     *
     * <p>Groups: {@code subject}, {@code quoted}.
     */
    static final Pattern NAME_ELEMENT_THEN_GAINS_QUOTED_PERMANENT = Pattern.compile(
        "(?i)^Name\\s+1\\s+Element\\.\\s+(?<subject>[A-Z][A-Za-z''\\-\\s()]+?)\\s+gains\\s+" +
        "\"(?<quoted>[^\"]*\\bthe\\s+named\\s+Element\\b[^\"]*)\"\\s*" +
        "\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.\\)\\s*$",
        Pattern.DOTALL
    );
    /**
     * "Name 1 Element. During this turn, if [CardName] is dealt damage by abilities of the named
     * Element, the damage becomes 0 instead." — (Rubicante-style) damage-only nullification,
     * scoped to abilities alone (Summons are not covered), with no targeting immunity.
     */
    static final Pattern STANDALONE_NAME_ELEMENT_NULLIFY_ABILITY_DAMAGE_ONLY = Pattern.compile(
        "(?i)Name\\s+1\\s+Element\\.\\s+During\\s+this\\s+turn,\\s+if\\s+" +
        "(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+is\\s+dealt\\s+damage\\s+by\\s+abilities\\s+of\\s+the\\s+named\\s+Element,\\s+" +
        "the\\s+damage\\s+becomes\\s+0\\s+instead\\s*\\.?"
    );
    /**
     * "Name 1 Element. [CardName] cannot be chosen by Summons or abilities of the named Element this turn."
     * Action ability: the player names an element, and the card gains immunity to that element this turn.
     */
    static final Pattern STANDALONE_NAME_ELEMENT_AND_IMMUNE = Pattern.compile(
        "(?i)Name\\s+1\\s+Element\\.\\s+" +
        "(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+Summons?\\s+or\\s+abilities\\s+of\\s+the\\s+named\\s+Element\\s+this\\s+turn\\s*\\.?"
    );
    /**
     * "[CardName] cannot be chosen by [your opponent's] Summons or abilities that share its Element."
     * — 5-148H Kam'lanaut, and 18-047H Bartz with the opponent named (group {@code opp}).
     * Passive field ability: immunity is checked dynamically against the resolving card's element.
     */
    static final Pattern STANDALONE_NAMED_CANNOT_BE_CHOSEN_BY_OWN_ELEMENT = Pattern.compile(
        "(?i)(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+(?<opp>(?:your\\s+)?opponent's\\s+)?" +
        "Summons?\\s+or\\s+abilities\\s+that\\s+share\\s+its\\s+Element\\s*\\.?"
    );
    /**
     * "[CardName] cannot be chosen by EX Bursts." — 30-083H Ravana, Savior of the Gnath. The printed
     * self form of 21-061H Ursula's side-wide, turn-scoped shield. Anchored end to end, and the name
     * is checked against the carrier, so it takes any name — Ravana's has a comma in it.
     */
    static final Pattern STANDALONE_NAMED_CANNOT_BE_CHOSEN_BY_EX_BURSTS = Pattern.compile(
        "(?i)^(?<name>.+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+EX\\s+Bursts?[.!]?\\s*$"
    );
    /**
     * "[CardName] cannot be chosen by [Element] Summons or [Element] abilities." (Royal Ripeness
     * 5-007H.) Passive field ability: the immunity is checked per resolution against the resolving
     * card's Elements.
     *
     * <p>The Element is captured rather than read off the carrier. Royal Ripeness names its own —
     * a Fire Monster shielded from Fire — but nothing in the wording requires that, and reading
     * the card instead would follow an Element override the text never mentions. That is exactly
     * the difference from {@link #STANDALONE_NAMED_CANNOT_BE_CHOSEN_BY_OWN_ELEMENT}, whose "share
     * its Element" does track the carrier, and from {@link #STANDALONE_NAME_ELEMENT_AND_IMMUNE},
     * where a player picks the Element on resolution.
     *
     * <p>The second Element is optional so "by Fire Summons or abilities" reads the same way, and
     * the backreference keeps a mismatched pair ("Fire Summons or Ice abilities") out — no such
     * printing exists, and one would mean two immunities rather than this one.
     *
     * <p>No player is named, so the shield binds whoever is choosing, the card's own controller
     * included.
     */
    static final Pattern STANDALONE_NAMED_CANNOT_BE_CHOSEN_BY_ELEMENT = Pattern.compile(
        "(?i)(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+" +
        "(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Summons?\\s+or\\s+" +
        "(?:\\k<element>\\s+)?abilit(?:y|ies)\\s*(?=[.!\"]|$)"
    );
    /**
     * "[CardName] cannot be chosen by a Multi-Element Forward's ability." (Kam'lanaut 18-072C.)
     *
     * <p>Passive field ability, and the narrowest immunity in the family: it reads the resolving
     * card rather than the target, and both halves of that reading matter — the source must be a
     * Forward and must carry more than one Element. A Summon is not a Forward, so it is never
     * blocked here no matter how many Elements it has.
     *
     * <p>No player is named, so the shield binds whoever is choosing, the card's own controller
     * included.
     */
    static final Pattern STANDALONE_NAMED_CANNOT_BE_CHOSEN_BY_MULTI_ELEMENT_FORWARD = Pattern.compile(
        "(?i)(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+" +
        "a\\s+Multi-Element\\s+Forward(?:'s|s')\\s+abilit(?:y|ies)\\s*\\.?"
    );
    /**
     * "The Job X [other than Y] Forwards/Characters you control cannot be chosen by
     * your opponent's Summons/abilities."
     * Group {@code job} is the job name; {@code excl} is the optional excluded card name.
     */
    static final Pattern STANDALONE_JOB_CANNOT_BE_CHOSEN = Pattern.compile(
        "(?i)The\\s+Job\\s+(?<job>[^.]+?)(?:\\s+other\\s+than\\s+(?<excl>[^.]+?))?" +
        "\\s+(?:Forwards?|Characters?)\\s+you\\s+control\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+" +
        "(?<scope>Summons?(?:\\s+or\\s+abilities)?|abilities)\\s*\\.?"
    );
    /**
     * "Players cannot cast Summons." — global static restriction while this card is on the field.
     * Both players are prevented from casting Summons from hand or break zone.
     */
    static final Pattern PLAYERS_CANNOT_CAST_SUMMONS = Pattern.compile(
        "(?i)^Players?\\s+cannot\\s+cast\\s+Summons?\\.?$"
    );
    /**
     * "All Summons in your Break Zone cannot be removed from the game by your opponent's
     * Summons or abilities." — protects the owner's BZ Summons from the opponent's RFG effects.
     */
    static final Pattern FA_BZ_SUMMONS_PROTECTED_FROM_OPP_RFG = Pattern.compile(
        "(?i)All\\s+Summons?\\s+in\\s+your\\s+Break\\s+Zone\\s+cannot\\s+be\\s+removed\\s+from\\s+the\\s+game\\s+" +
        "by\\s+your\\s+opponent.?s\\s+(?:Summons?\\s+or\\s+)?abilities[.!]?"
    );
    /**
     * "All cards in your Break Zone cannot be removed from the game by your opponent's Summons or
     * abilities." — Lenna 18-100L, Ultimecia 22-073L.
     *
     * <p>{@link #FA_BZ_SUMMONS_PROTECTED_FROM_OPP_RFG} with the card type widened from Summons to
     * everything; the two are otherwise the same sentence and are enforced together, the narrow one
     * asking additionally whether the card being removed is a Summon.
     *
     * <p>Distinct from {@link #FA_BZ_CARDS_PROTECTED_FROM_OPP_CHOICE}, which covers the same cards
     * against a different verb. That one stops the opponent <em>choosing</em> a Break Zone card at
     * all, and so does nothing against a sweep that names no card; this one stops the removal
     * itself, chosen or not.
     */
    static final Pattern FA_BZ_CARDS_PROTECTED_FROM_OPP_RFG = Pattern.compile(
        "(?i)All\\s+cards\\s+in\\s+your\\s+Break\\s+Zone\\s+cannot\\s+be\\s+removed\\s+from\\s+the\\s+game\\s+" +
        "by\\s+your\\s+opponent.?s\\s+(?:Summons?\\s+or\\s+)?abilit(?:y|ies)[.!]?"
    );
    /**
     * "All cards in your Break Zone cannot be chosen by your opponent's Summons or abilities."
     * (Kalmia 18-090R.) Wider than {@link #FA_BZ_SUMMONS_PROTECTED_FROM_OPP_RFG} on both axes:
     * every card type rather than Summons alone, and every way an opponent's effect could choose
     * one rather than removal from the game specifically.
     *
     * <p>"Chosen" is the operative word. An effect that takes the whole zone without choosing —
     * "remove all cards in your opponent's Break Zone from the game" — is not stopped by this,
     * because it never chooses anything.
     */
    static final Pattern FA_BZ_CARDS_PROTECTED_FROM_OPP_CHOICE = Pattern.compile(
        "(?i)All\\s+cards\\s+in\\s+your\\s+Break\\s+Zone\\s+cannot\\s+be\\s+chosen\\s+by\\s+" +
        "your\\s+opponent.?s\\s+(?:Summons?\\s+or\\s+)?abilit(?:y|ies)[.!]?"
    );
    /**
     * "[CardName] cannot become dull by your opponent's Summons or abilities."
     * Permanent self-protection while this card is on the field.
     */
    static final Pattern STANDALONE_NAMED_CANNOT_BECOME_DULL_OPP = Pattern.compile(
        "(?i)(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+become\\s+dull\\s+by\\s+your\\s+opponent's\\s+" +
        "(?:Summons?(?:\\s+or\\s+abilities)?|abilities)\\s*\\.?"
    );
    /**
     * "[CardName] cannot be returned to its owner's hand by [your] opponent's Summons or abilities."
     * Permanent self-protection while this card is on the field (Gilgamesh).
     */
    static final Pattern STANDALONE_NAMED_CANNOT_BE_RETURNED_TO_HAND_OPP = Pattern.compile(
        "(?i)(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+returned\\s+to\\s+(?:its|their)\\s+owner's\\s+hand" +
        "\\s+by\\s+(?:your\\s+)?opponent's\\s+(?:Summons?(?:\\s+or\\s+abilities)?|abilities)\\s*\\.?"
    );
    /**
     * "Characters you control cannot be returned to their owner's hand by your opponent's
     * Summons or abilities." — blanket protection for every character the controller controls
     * while this card is on the field.
     */
    static final Pattern STANDALONE_CHARACTERS_CANNOT_BE_RETURNED_TO_HAND_OPP = Pattern.compile(
        "(?i)Characters\\s+you\\s+control\\s+cannot\\s+be\\s+returned\\s+to\\s+their\\s+owner's\\s+hand" +
        "\\s+by\\s+(?:your\\s+)?opponent's\\s+(?:Summons?(?:\\s+or\\s+abilities)?|abilities)\\s*\\.?"
    );
    /**
     * "[CardName] cannot be put into the Break Zone by [your] opponent's Summons or abilities."
     * Permanent self-protection while this card is on the field (Black Tortoise l'Cie Gilgamesh).
     */
    static final Pattern STANDALONE_NAMED_CANNOT_BE_PUT_INTO_BZ_OPP = Pattern.compile(
        "(?i)(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+cannot\\s+be\\s+put\\s+into\\s+the\\s+Break\\s+Zone" +
        "\\s+by\\s+(?:your\\s+)?opponent's\\s+(?:Summons?(?:\\s+or\\s+abilities)?|abilities)\\s*\\.?"
    );
    /** "Negate all [the] damage dealt to all the Forwards/Characters you control." */
    static final Pattern STANDALONE_NEGATE_DAMAGE_OWN = Pattern.compile(
        "(?i)Negate\\s+all\\s+(?:the\\s+)?damage\\s+dealt\\s+to\\s+all\\s+the\\s+" +
        "(?:Forwards?|Characters?)\\s+you\\s+control\\.?"
    );
    /**
     * "Activate all the Forwards/Characters you control and negate all [the] damage dealt to them."
     * Handled by {@link #tryParseNegateAllDamage} before {@link #tryParseAllFieldEffect}
     * so that the "activate all" part does not consume the full text without the negate clause.
     */
    static final Pattern STANDALONE_ACTIVATE_AND_NEGATE_DAMAGE_OWN = Pattern.compile(
        "(?i)Activate\\s+all\\s+the\\s+(?:Forwards?|Characters?)\\s+you\\s+control" +
        "\\s+and\\s+negate\\s+all\\s+(?:the\\s+)?damage\\s+dealt\\s+to\\s+them\\.?"
    );
    /** "During this turn, if a Forward you control is dealt damage less than its power, the damage becomes 0 instead." */
    static final Pattern STANDALONE_NONLETHAL_PROTECTION = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+if\\s+a\\s+Forward\\s+you\\s+control\\s+is\\s+dealt\\s+damage\\s+less\\s+than\\s+its\\s+power,\\s+the\\s+damage\\s+becomes\\s+0\\s+instead\\.?"
    );
    /** "During this turn, if a Forward you control is dealt damage, reduce the damage by N instead." */
    static final Pattern STANDALONE_GLOBAL_DMG_REDUCTION = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+if\\s+a\\s+Forward\\s+you\\s+control\\s+is\\s+dealt\\s+damage,\\s+reduce\\s+the\\s+damage\\s+by\\s+(?<reduction>\\d+)\\s+instead\\.?"
    );
    /**
     * "During this turn, if &lt;cardName&gt; is dealt damage by your opponent's Summons or abilities,
     * the damage becomes 0 instead."
     */
    static final Pattern STANDALONE_NULLIFY_ABILITY_DAMAGE = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+if\\s+(?<card>.+?)\\s+is\\s+dealt\\s+damage\\s+by\\s+your\\s+opponent's\\s+Summons?\\s+or\\s+abilities,\\s+the\\s+damage\\s+becomes\\s+0\\s+instead\\.?"
    );
    /**
     * "During this turn, the next damage dealt to [name] becomes 0 instead."
     * "The next damage dealt to Card Name [name] becomes 0 this turn."
     * Group {@code source}, when printed, is the only kind of damage the shield answers: "by a
     * Summon or an ability" (Mont Leonis 16-082H) or "by a Forward" (Ark Angel EV 8-089R).
     */
    static final Pattern STANDALONE_SHIELD_NEXT_DMG_ZERO_NAMED = Pattern.compile(
        "(?i)(?:During\\s+this\\s+turn,\\s+)?the\\s+next\\s+damage\\s+dealt\\s+to\\s+(?!(?:it|him|them)\\b)(?:Card\\s+Name\\s+)?(?<name>[A-Za-z][^.]+?)" +
        "(?:\\s+by\\s+(?<source>a\\s+Summon\\s+or\\s+an\\s+ability|a\\s+Forward),?)?" +
        "\\s+becomes\\s+0\\s+(?:instead|this\\s+turn)[.!]?"
    );
    /** "During this turn, the next damage dealt to [name] is reduced by N instead." — named card, not pronoun. */
    static final Pattern STANDALONE_SHIELD_NEXT_DMG_REDUCTION_NAMED = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+(?!(?:it|them)\\b)(?<name>[A-Za-z][^.]+?)\\s+is\\s+reduced\\s+by\\s+(?<reduction>\\d+)\\s+instead[.!]?"
    );
    /** "The damage dealt to Forwards opponent controls cannot be reduced this turn." */
    static final Pattern STANDALONE_DISABLE_OPPONENT_DMG_REDUCTION = Pattern.compile(
        "(?i)The\\s+damage\\s+dealt\\s+to\\s+Forwards?\\s+(?:your\\s+)?opponent\\s+controls\\s+cannot\\s+be\\s+reduced\\s+this\\s+turn\\.?"
    );
    /** "This damage cannot be reduced." — modifier on a preceding damage sentence. */
    static final Pattern CANNOT_BE_REDUCED_PATTERN = Pattern.compile(
        "(?i)This\\s+damage\\s+cannot\\s+be\\s+reduced[.!]?"
    );

    // =========================================================================================
    // Activation, extra attacks and search denial
    // =========================================================================================
    /**
     * Matches "Activate &lt;cardName&gt;[.]" as a standalone named-card activate effect.
     * Also handles "Activate Card Name X [and Card Name Y] [you control]" for
     * multi-target Card Name notation.
     * Excludes the pronoun forms ("Activate it/them") and the mass form ("Activate all …"),
     * which are handled separately.
     */
    static final Pattern ACTIVATE_NAMED_CARD = Pattern.compile(
        // The lookbehind is what keeps "it does not activate during its controller's Active
        // Phase" (Vincent 16-024H, Unei 5-027R) out: read case-insensitively and with
        // find(), the bare verb matched inside that sentence and took "during its
        // controller's Active Phase" for a card name -- an activate aimed at the very card
        // the sentence locks down.
        "(?i)(?<!\\bnot )Activate\\s+(?!(?:it|them|all)\\b)(?<card>[A-Za-z][^.]+?)\\.?\\s*$"
    );
    /**
     * Matches "[CardName] (will|does) not activate during your next Active Phase." — the price nine
     * printings pay for an oversized effect: Kain 1-127H's and Magitek Armor 15-099C's free Break,
     * Barret 20-016R's 10000 damage, Sazh 1-013H's and Ram 21-078C's cheap ability, Adelle 23-040L's
     * mass activate, Gigas 6-070C's borrowed attack trigger, and the two attack triggers that carry
     * it alone — Lorenzo 17-084C and Jack 3-111H, who writes "does not" where the rest write
     * "will not".
     *
     * <p>Anchored at both ends, and checked against {@code source.name()} by
     * {@link #tryParseSelfSkipNextActivePhase}. Seven of the nine print it as the tail sentence of
     * an action ability, where it reaches the parser as a secondary clause on its own; anchoring is
     * what keeps it from also being found inside the sentence it follows.
     *
     * <p>Distinct from {@link #FOLLOWUP_DOES_NOT_ACTIVATE_WHILE_NAMED_ON_FIELD}, which is a standing
     * lock on a card a choice picked, held while its warden stands. This one is one phase, once, and
     * always on the card that printed it.
     */
    static final Pattern SELF_SKIP_NEXT_ACTIVE_PHASE = Pattern.compile(
        "(?i)^\\s*(?<name>[A-Za-z][^.]*?)\\s+(?:will|does)\\s+not\\s+activate\\s+during\\s+" +
        "your\\s+next\\s+Active\\s+Phase[.!]?\\s*$"
    );
    /**
     * Matches "[name] can attack once more this turn." A quotation is left to the grant it is part
     * of: "Galuf gains +10000 power and "Galuf can attack once more this turn."" (12-056H).
     */
    static final Pattern ATTACK_ONCE_MORE = Pattern.compile(
        "(?i)^(?<name>[A-Za-z][^.\"]+?)\\s+can\\s+attack\\s+once\\s+more\\s+this\\s+turn[.!]?"
    );
    /** Matches "During this turn, your opponent may only declare attack once." */
    static final Pattern OPPONENT_ATTACK_ONCE_THIS_TURN = Pattern.compile(
        "(?i)During\\s+this\\s+turn,?\\s+your\\s+opponent\\s+may\\s+only\\s+declare\\s+attack\\s+once\\.?"
    );
    static final Pattern OPPONENT_CANNOT_SEARCH_THIS_TURN = Pattern.compile(
        "(?i)During\\s+this\\s+turn,?\\s+your\\s+opponent\\s+cannot\\s+search\\.?"
    );
    /**
     * "During this turn, your opponent cannot cast any cards." — Vayne 28-117H's parting shot, the
     * corpus's only total cast prohibition.
     *
     * <p>"any cards" is required rather than optional, which is what keeps this off the narrower
     * printing beside it: {@link #OPPONENT_CANNOT_CAST_SUMMONS_THIS_TURN} bans one card type, is
     * answered by a different gate, and would ban everything if this pattern claimed it.
     */
    static final Pattern OPPONENT_CANNOT_CAST_ANY_CARDS_THIS_TURN = Pattern.compile(
        "(?i)^During\\s+this\\s+turn,?\\s+your\\s+opponent\\s+cannot\\s+cast\\s+any\\s+cards\\s*[.!]?$"
    );
    /**
     * "During this turn, your opponent cannot cast Summons." — Sol (FFBE) 18-106H's third modal
     * action, and the corpus's only one-card-type cast prohibition.
     *
     * <p>Distinct from {@link #OPPONENT_CANNOT_CAST_ANY_CARDS_THIS_TURN} at both ends. There the
     * ban is total and is answered by the cast-limit gate, which is asked without a card; here it
     * is a type ban, so it can only be answered where a card is in hand —
     * {@code MainWindow.summonCastBlocked}, beside "Players cannot cast Summons." (15-021R General
     * Leo), which bans the same card type for both players and for as long as its card stands.
     */
    static final Pattern OPPONENT_CANNOT_CAST_SUMMONS_THIS_TURN = Pattern.compile(
        "(?i)^During\\s+this\\s+turn,?\\s+your\\s+opponent\\s+cannot\\s+cast\\s+Summons\\s*[.!]?$"
    );
    /** Splits "and Card Name" within an activate target list. */
    static final Pattern ACTIVATE_AND_CARD_NAME_SPLIT = Pattern.compile(
        "(?i)\\s+and\\s+Card\\s+Name\\s+"
    );
    /**
     * The target group of {@link #ACTIVATE_NAMED_CARD} with a second effect joined on: "Johnny and
     * draw 1 card" (26-109R). An "and" opening another Card Name is part of the target list instead.
     */
    static final Pattern ACTIVATE_NAMED_AND_EFFECT = Pattern.compile(
        "(?i)^(?<card>.+?)\\s+and\\s+(?!Card\\s+Name\\b)(?<rest>.+)$"
    );
    /** Matches "Remove &lt;cardName&gt; from [the] Battle." — Escape-type ability effect. */
    static final Pattern REMOVE_FROM_BATTLE = Pattern.compile(
        "(?i)Remove\\s+(?<card>.+?)\\s+from\\s+(?:the\\s+)?Battle\\.?\\s*$"
    );
    /**
     * Matches "name 1 card type. Then, your opponent discard 1 card.
     * If the discarded card is the named card type, you draw 1 card."
     */
    static final Pattern NAME_CARD_TYPE_OPP_DISCARD_DRAW_IF_MATCH = Pattern.compile(
        "(?i)name\\s+1\\s+card\\s+type[.!]?\\s+Then,?\\s+your\\s+opponent\\s+discards?\\s+1\\s+card[.!]?\\s+" +
        "If\\s+the\\s+discarded\\s+card\\s+is\\s+the\\s+named\\s+card\\s+type,\\s+you\\s+draw\\s+1\\s+card[.!]?"
    );

    // =========================================================================================
    // Each-player and opponent-directed effects
    // =========================================================================================
    /**
     * Matches "Your opponent [also] discards N card(s) [from his/her/their hand]". Group 1 = N.
     *
     * <p>"also" is admitted because it is pure connective: it marks the discard as a second effect
     * alongside one the sentence before already applied, and says nothing about the discard itself.
     * 24-020C Ulmia is the only printing of it in the corpus — "choose 1 Character. Freeze it. If
     * you control a Category XI Forward, your opponent also discards 1 card." — where the word sat
     * between an otherwise ordinary control gate and an otherwise ordinary discard and left the
     * whole second sentence unread.
     *
     * <p>Safe to widen despite scanning with {@code find()} because both parsers that read the
     * conditional wording are dispatched ahead of {@code tryParseOpponentDiscard}: the choose chain
     * at the top of {@code parse()} claims Ulmia's ability whole, and {@code CONTROL_CONDITION_GATE}
     * claims her second sentence with its gate intact. Neither ordering is incidental — dropping
     * below either would turn this into an unconditional discard that ignores the Category XI
     * requirement.
     */
    static final Pattern OPPONENT_DISCARD = Pattern.compile(
        "(?i)Your\\s+opponent\\s+(?:also\\s+)?discards?\\s+(\\d+)\\s+cards?" +
        "(?:\\s+from\\s+(?:his/her|his|her|their)\\s+hand)?[.!]?"
    );
    /**
     * "Your opponent discards N card(s)" at a rate over what this player controls, the rate on either
     * side of it: "For each Job PSICOM you control, …" (7-032R Jihl Nabaat), "… for each Ice Backup you
     * control" (22-024L Kurasame). Groups with a {@code 2} belong to the trailing form.
     */
    static final Pattern OPPONENT_DISCARD_FOR_EACH = Pattern.compile(
        "(?i)^(?:For\\s+each\\s+(?:Job\\s+(?<job>[^,]+?)|(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<type>Forward|Backup|Monster|Character))\\s+you\\s+control,\\s*)?" +
        "Your\\s+opponent\\s+discards?\\s+(?<count>\\d+)\\s+cards?(?:\\s+from\\s+(?:his/her|his|her|their)\\s+hand)?" +
        "(?:\\s+for\\s+each\\s+(?:Job\\s+(?<job2>[^,.]+?)|(?:(?<element2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<type2>Forward|Backup|Monster|Character))\\s+you\\s+control)?[.!]?$"
    );
    /** Matches "Each player discards N card(s) [from his/her/their hand]". Group {@code count} = N. */
    static final Pattern EACH_PLAYER_DISCARD = Pattern.compile(
        "(?i)each\\s+player\\s+discards?\\s+(?<count>\\d+)\\s+cards?" +
        "(?:\\s+from\\s+(?:his/her|his|her|their)\\s+hand)?[.!]?"
    );
    /** Matches "Each player draws N card(s)." Group {@code count} = N. */
    static final Pattern EACH_PLAYER_DRAW = Pattern.compile(
        "(?i)each\\s+player\\s+draws?\\s+(?<count>\\d+)\\s+cards?[.!]?"
    );
    /**
     * Matches "At the end of the/this turn, each player draws N card(s)." whole (17-037C Harley).
     * Group {@code draw} = the {@link #EACH_PLAYER_DRAW} sentence that waits.
     */
    static final Pattern END_OF_TURN_EACH_PLAYER_DRAW = Pattern.compile(
        "(?i)At\\s+the\\s+end\\s+of\\s+(?:the|this)\\s+turn,\\s+" +
        "(?<draw>each\\s+player\\s+draws?\\s+\\d+\\s+cards?[.!]?)"
    );
    /**
     * Matches "Each player selects N [card|Forward|Backup|Monster|Character](s) from their Break
     * Zone and adds it/them to their hand." — Cu Chaspel 18-021R (any card), Serafie 1-109R
     * (Forwards only).
     * <ul>
     *   <li>Group {@code count} — N</li>
     *   <li>Group {@code type}  — the card-type filter; "card" means no restriction</li>
     * </ul>
     */
    static final Pattern EACH_PLAYER_SALVAGE_FROM_BREAK_ZONE = Pattern.compile(
        "(?i)each\\s+player\\s+selects?\\s+(?<count>\\d+)\\s+" +
        "(?<type>card|Forward|Backup|Monster|Character)s?\\s+from\\s+" +
        "(?:their|his/her|his|her)\\s+Break\\s+Zone\\s+and\\s+adds?\\s+(?:it|them)\\s+to\\s+" +
        "(?:their|his/her|his|her)\\s+hand[.!]?"
    );
    /**
     * Matches "select N [Forward|Backup|Monster|Character] in/from your Break Zone and add it to your hand."
     * Group {@code count} = N; {@code type} = card type word.
     */
    static final Pattern SELECT_CHARACTER_FROM_BZ_TO_HAND = Pattern.compile(
        "(?i)^select\\s+(?<count>\\d+)\\s+(?<type>Forward|Backup|Monster|Character)s?" +
        "\\s+(?:in|from)\\s+your\\s+Break\\s+Zone\\s+and\\s+add\\s+it\\s+to\\s+your\\s+hand[.!]?$"
    );
    /** Ceodore: "Choose 1 Card with Warp in your Break Zone. Add it to your hand." */
    static final Pattern CHOOSE_WARP_CARD_FROM_BZ_TO_HAND = Pattern.compile(
        "(?i)^choose\\s+1\\s+Card\\s+with\\s+Warp\\s+(?:in|from)\\s+your\\s+Break\\s+Zone[.!]?\\s+" +
        "Add\\s+it\\s+to\\s+your\\s+hand[.!]?$"
    );
    /**
     * Matches "Each player who doesn't control N or more Forwards discards M card(s) [from their hand]."
     * Groups: {@code min} — forward threshold; {@code count} — cards to discard.
     */
    static final Pattern EACH_PLAYER_WHO_DOESNT_CONTROL_FORWARDS_DISCARD = Pattern.compile(
        "(?i)each\\s+player\\s+who\\s+doesn't\\s+control\\s+(?<min>\\d+)\\s+or\\s+more\\s+Forwards?" +
        "\\s+discards?\\s+(?<count>\\d+)\\s+cards?" +
        "(?:\\s+from\\s+(?:his/her|his|her|their)\\s+hand)?[.!]?"
    );
    /**
     * Matches the compound form "Each player discards N cards. If you control [Card Name (X)] /
     * Card Name X, your opponent discards M more cards [from his/her/their hand]".
     * Groups: {@code count}, {@code bracketname} or {@code plainname}, {@code extra}.
     */
    static final Pattern EACH_PLAYER_DISCARD_WITH_CONDITIONAL = Pattern.compile(
        "(?i)each\\s+player\\s+discards?\\s+(?<count>\\d+)\\s+cards?" +
        "(?:\\s+from\\s+(?:his/her|his|her|their)\\s+hand)?[.!]?\\s+" +
        "if\\s+you\\s+control\\s+" +
        "(?:\\[Card\\s+Name\\s+\\((?<bracketname>[^)]+)\\)\\]|Card\\s+Name\\s+(?<plainname>\\S+))" +
        ",\\s+your\\s+opponent\\s+discards?\\s+(?<extra>\\d+)\\s+more\\s+cards?" +
        "(?:\\s+from\\s+(?:his/her|his|her|their)\\s+hand)?[.!]?"
    );
    /**
     * Matches "Each player selects 1 Forward they control. Deal them N damage."
     * Group {@code amount} — damage dealt to each selected Forward.
     */
    static final Pattern EACH_PLAYER_SELECT_FORWARD_DAMAGE = Pattern.compile(
        "(?i)each\\s+player\\s+selects?\\s+1\\s+Forward\\s+they\\s+control[.!]?\\s+" +
        "Deal\\s+them\\s+(?<amount>\\d+)\\s+damage[.!]?"
    );
    /**
     * Matches "Both players select 1 Forward [of cost N or less/more] they control and put it into
     * the Break Zone", and the same effect written as two sentences ending "Break them." —
     * 28-077R Wicked Thunder's "each player selects 1 Forward of cost 3 or more they control.
     * Break them."
     *
     * <p>Either ending is one effect: each side loses a Forward of its own choosing, simultaneously.
     * Reading the second as a separate "Break them." sentence would leave it with no selection in
     * front of it, which is the shape the trailing-clause chain resolves as breaking everything.
     * The two endings differ in kind: the first is a put, the second a break, which "cannot be
     * broken" stops.
     *
     * <p>Groups: {@code cost} / {@code costcmp} — the optional threshold on what may be picked;
     * {@code brk} — present for the "Break them." ending.
     */
    static final Pattern BOTH_PLAYERS_SELECT_FORWARD_TO_BREAK_ZONE = Pattern.compile(
        "(?i)(?:Both|Each)\\s+players?\\s+selects?\\s+1\\s+Forward" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+(?<costcmp>less|more))?" +
        "\\s+(?:they|he/she)\\s+controls?" +
        "(?:\\s+and\\s+puts?\\s+it\\s+into\\s+the\\s+Break\\s+Zone|(?<brk>[.!]?\\s+Break\\s+them))[.!]?"
    );
    /**
     * Matches "select 1 [type] of cost N or less other than [name] you control. Put it into the Break Zone."
     * Groups: {@code type}, {@code costval}, {@code excludename}.
     */
    static final Pattern SELECT_1_CHAR_COST_LE_EXCL_TO_BZ = Pattern.compile(
        "(?i)^[Ss]elect\\s+1\\s+(?<type>Forward|Backup|Monster|Character)\\s+of\\s+cost\\s+(?<costval>\\d+)\\s+or\\s+less\\s+" +
        "other\\s+than\\s+(?<excludename>.+?)\\s+you\\s+control[.!]?\\s+Put\\s+it\\s+into\\s+the\\s+Break\\s+Zone[.!]?$"
    );
    static final Pattern SELECT_1_CHARACTER_YOU_CONTROL_TO_BZ = Pattern.compile(
        "(?i)^[Ss]elect\\s+1\\s+(?<type>Forward|Backup|Monster|Character)\\s+you\\s+control[.!]?\\s+Put\\s+it\\s+into\\s+the\\s+Break\\s+Zone[.!]?$"
    );
    /**
     * Matches "Select 1 [type] you control. Break it." — 13-111C Delita's first selectable action.
     *
     * <p>The break-verb sibling of {@link #SELECT_1_CHARACTER_YOU_CONTROL_TO_BZ}, and a separate
     * pattern because the two verbs are separate operations: that one's "put it into the Break
     * Zone" is not a break and no "cannot be broken" protection answers it, while this one's is
     * and every such protection does. Anchored end to end like its sibling, so neither can take
     * the other's followup off the front of a longer text.
     */
    static final Pattern SELECT_1_CHARACTER_YOU_CONTROL_BREAK = Pattern.compile(
        "(?i)^[Ss]elect\\s+1\\s+(?<type>Forward|Backup|Monster|Character)\\s+you\\s+control[.!]?\\s+Break\\s+it[.!]?$"
    );
    /**
     * 14-098R Ultimecia: "Select 1 Forward you control. Put it into the Break Zone. When you do so,
     * choose 1 Forward of the same cost as the Forward you put into the Break Zone. You gain
     * control of it."
     *
     * <p>Read as one sentence rather than assembled from the two halves it is written as, because
     * the price the second half names is set by the answer to the first: "the same cost as the
     * Forward you put into the Break Zone" is a number nothing knows until the player has picked.
     * The whole text is matched with no capture groups — every part of it is fixed, and the one
     * card that prints it is the only card that could.
     *
     * <p>Must precede {@link #SELECT_1_CHARACTER_YOU_CONTROL_TO_BZ}, whose parser anchors at both
     * ends and so declines this text, and the generic choose chain, which reads the third sentence
     * on its own under {@code find()} and would let the user take any Forward at all.
     */
    static final Pattern SELECT_OWN_FWD_TO_BZ_GAIN_CONTROL_SAME_COST = Pattern.compile(
        "(?i)^[Ss]elect\\s+1\\s+Forward\\s+you\\s+control[.!]\\s+" +
        "Put\\s+it\\s+into\\s+the\\s+Break\\s+Zone[.!]\\s+" +
        "When\\s+you\\s+do\\s+so,\\s+choose\\s+1\\s+Forward\\s+of\\s+the\\s+same\\s+cost\\s+as\\s+" +
        "the\\s+Forward\\s+you\\s+put\\s+into\\s+the\\s+Break\\s+Zone[.!]\\s+" +
        "You\\s+gain\\s+control\\s+of\\s+it[.!]?$"
    );
    /**
     * Matches "Each player selects up to N Forwards or Monsters he/she/they controls/control
     * (select as many as possible). Put them into the Break Zone."
     * Groups: {@code count} — max per player; {@code targets} — card type(s).
     */
    static final Pattern EACH_PLAYER_SELECT_UP_TO_N_TO_BREAK_ZONE = Pattern.compile(
        "(?i)Each\\s+player\\s+selects?\\s+up\\s+to\\s+(?<count>\\d+)\\s+" +
        "(?<targets>Forwards?(?:\\s+(?:and/or|or)\\s+(?:Monsters?|Backups?))?|Monsters?|Characters?)\\s+" +
        "(?:he/she|they)\\s+controls?\\s*" +
        "(?:\\(select\\s+as\\s+many\\s+as\\s+possible\\)[.!]?\\s*)?" +
        "Put\\s+them\\s+into\\s+the\\s+Break\\s+Zone[.!]?"
    );
    /**
     * The dull-and-Freeze sibling of {@link #EACH_PLAYER_SELECT_UP_TO_N_TO_BREAK_ZONE} — Cloud of
     * Darkness 10-028L's "each player selects up to 2 active Characters he/she controls (select as
     * many as possible). Dull them and Freeze them.", the only printing of this shape.
     *
     * <p>"up to N" with "(select as many as possible)" behind it is not a choice about how many:
     * both players take min(N, eligible), and the only choice is which. The parenthetical is what
     * says so, so it is required here rather than optional as it is in the sibling above.
     *
     * <p>"active" is a state filter on the pool, not decoration: a card already dull cannot be
     * selected, which is what keeps a second attack in the same turn from finding the same
     * Characters again. Groups: {@code count}, {@code targets}.
     */
    static final Pattern EACH_PLAYER_SELECT_UP_TO_N_ACTIVE_DULL_FREEZE = Pattern.compile(
        "(?i)Each\\s+player\\s+selects?\\s+up\\s+to\\s+(?<count>\\d+)\\s+active\\s+" +
        "(?<targets>Characters?|Forwards?|Backups?|Monsters?)\\s+" +
        "(?:he/she|they)\\s+controls?\\s*" +
        "\\(select\\s+as\\s+many\\s+as\\s+possible\\)[.!]?\\s*" +
        "Dull\\s+them\\s+and\\s+Freeze\\s+them[.!]?"
    );
    /**
     * Matches "Your opponent selects up to N Forwards they control. Then, put all the Forwards
     * opponent controls other than the selected Forwards into the Break Zone." — Cloud of Darkness
     * 25-092C, where the opponent's picks are the ones that <em>survive</em>.
     *
     * <p>Both sentences are read together rather than left to the sentence splitter, and it has to
     * be that way round: the second reads on its own as an unbounded "put all the Forwards opponent
     * controls into the Break Zone", so a split resolves it with no selection in front of it and
     * takes the row entire.
     *
     * <p>Kept apart from {@link #OPPONENT_SELECTS_PATTERN}, whose followup acts <em>on</em> what the
     * opponent picked. That one requires a bare count and so does not reach "up to N"; the
     * distinction is worth keeping anyway, because the two readings of this text are opposites.
     * Group: {@code count}.
     */
    static final Pattern OPP_SELECTS_UP_TO_N_FORWARDS_BREAK_REST = Pattern.compile(
        "(?is)^Your\\s+opponent\\s+selects?\\s+up\\s+to\\s+(?<count>\\d+)\\s+Forwards?\\s+" +
        "(?:they|he\\s*/\\s*she|he|she)\\s+controls?[.!]\\s*" +
        "(?:Then,?\\s+)?[Pp]ut\\s+all\\s+(?:the\\s+)?Forwards?\\s+" +
        "(?:(?:your\\s+)?opponent\\s+controls?\\s+)?" +
        "other\\s+than\\s+the\\s+selected\\s+Forwards?\\s+into\\s+the\\s+Break\\s+Zone[.!]?\\s*$"
    );
    /**
     * The two-sided sibling of {@link #OPP_SELECTS_UP_TO_N_FORWARDS_BREAK_REST}: "Each player
     * selects N Forwards they control." followed by a sentence sweeping every Forward that was not
     * selected — on <em>both</em> rows, the controller's included — into the Break Zone. Cloud of
     * Darkness 1-158H and 18-091R, the only two printings, and the whole of the family with its
     * opponent-only cousin above.
     *
     * <p>One pattern for both because they differ only in how the sweep is phrased: 18-091R gives
     * it as an imperative ("Then, put all the Forwards other than the selected Forwards into the
     * Break Zone.") and 1-158H in the passive ("All the Forwards that were not selected are put
     * into the Break Zone."). Neither says whose Forwards, and that silence is the effect — it is
     * what separates these two from 25-092C, which spells out "opponent controls".
     *
     * <p>Read as one pattern for the reason its cousin is: either sweep reads on its own as an
     * unbounded "every Forward into the Break Zone", so a sentence split resolves it with no
     * selection in front of it and empties the board.
     *
     * <p>{@code upto} is carried because the wording admits it, though neither printing uses it —
     * both say a plain "1", which is a selection the player must make rather than one they may
     * decline. Group: {@code count}.
     */
    static final Pattern EACH_PLAYER_SELECTS_FORWARDS_BREAK_REST = Pattern.compile(
        "(?is)^Each\\s+player\\s+selects?\\s+(?<upto>up\\s+to\\s+)?(?<count>\\d+)\\s+Forwards?\\s+" +
        "(?:they|he\\s*/\\s*she|he|she)\\s+controls?[.!]\\s*" +
        "(?:" +
            "(?:Then,?\\s+)?put\\s+all\\s+(?:the\\s+)?Forwards?\\s+" +
            "other\\s+than\\s+the\\s+selected\\s+Forwards?\\s+into\\s+the\\s+Break\\s+Zone" +
        "|" +
            "All\\s+(?:the\\s+)?Forwards?\\s+that\\s+(?:were|was)\\s+not\\s+selected\\s+" +
            "(?:are|is)\\s+put\\s+into\\s+the\\s+Break\\s+Zone" +
        ")[.!]?\\s*$"
    );
    /**
     * Matches "Each player reveals the top card of his/her deck. Each player who revealed a
     * [type] may play it onto the field." Group {@code type} = card type condition.
     */
    static final Pattern EACH_PLAYER_REVEAL_CHARACTER_MAY_PLAY = Pattern.compile(
        "(?i)^\\s*Each\\s+player\\s+reveals?\\s+the\\s+top\\s+card\\s+of\\s+" +
        "(?:his/her|his|her|their)\\s+deck[.!]?\\s+" +
        "Each\\s+player\\s+who\\s+revealed\\s+(?:a\\s+)?(?<type>Forward|Backup|Character|Monster)\\s+" +
        "may\\s+play\\s+it\\s+onto\\s+the\\s+field[.!]?\\s*$"
    );
    /**
     * Matches "each player may search for N Forward(s) of power X or more and add it/them to his/her hand."
     * Groups: {@code count}, {@code power}.
     */
    static final Pattern EACH_PLAYER_MAY_SEARCH_FORWARD_MIN_POWER = Pattern.compile(
        "(?i)^\\s*each\\s+player\\s+may\\s+search\\s+for\\s+(?<count>\\d+)\\s+Forwards?\\s+" +
        "of\\s+power\\s+(?<power>\\d+)\\s+or\\s+more\\s+and\\s+add\\s+it(?:/them|s)?\\s+to\\s+" +
        "(?:his/her|his|her|their)\\s+hand[.!]?\\s*$"
    );

    // =========================================================================================
    // Discard and mill
    // =========================================================================================
    /** Matches "Discard your hand. Then, draw N card(s)." Group 1 = draw count. */
    static final Pattern DISCARD_HAND_THEN_DRAW = Pattern.compile(
        "(?i)Discard\\s+your\\s+hand[.,]?\\s+[Tt]hen[,]?\\s+draw\\s+(\\d+)\\s+cards?[.!]?\\s*$"
    );
    /**
     * Matches "Discard your hand." as a standalone effect, and 6-018R Neo Bahamut's "Discard all
     * your hand."
     */
    static final Pattern DISCARD_HAND = Pattern.compile(
        "(?i)Discard\\s+(?:all\\s+)?your\\s+hand[.!]?\\s*$"
    );
    /**
     * Matches "discard 1 &lt;Type&gt;." — player discards one card of the named type from hand.
     * Used as the primary clause in "discard 1 X. When you do so, Y." sequences.
     * The "you may" qualifier is stripped by the AutoAbility parser before this is reached.
     */
    static final Pattern DISCARD_TYPE = Pattern.compile(
        "(?i)discard\\s+1\\s+(?<type>Summon|Forward|Backup|Monster|Character)[.!]?"
    );
    /**
     * The whole of what an offer opening on "discard 1 …." takes: "Summon or Job Eikon" (29-095H Ramuh),
     * "Job Chaos" (14-018C), "Category VII Character" (25-003C AVALANCHE Member), as
     * {@code CardFilters.matchesDiscardType} reads it.
     */
    static final Pattern LEADING_DISCARD_SPEC = Pattern.compile(
        "(?i)^discard\\s+1\\s+(?<type>(?:Job\\s|Category\\s|Summon\\b|Forward\\b|Backup\\b|Monster\\b|Character\\b)[^.]*?)(?:\\s+from\\s+your\\s+hand)?\\.");
    /**
     * "discard 1 Category VII Character." on its own — 25-003C AVALANCHE Member's cost, whose
     * "When you do so" payoff WhenYouDoSo gates on the discard having happened. Anchored: the
     * category is the whole point of the cost, so nothing longer is read as it.
     * Group {@code spec} is handed to the discard-type vocabulary as printed.
     */
    static final Pattern DISCARD_CATEGORY_TYPE_STANDALONE = Pattern.compile(
        "(?i)^discard\\s+1\\s+(?<spec>Category\\s+\\S+\\s+(?:Summon|Forward|Backup|Monster|Character|card)s?)[.!]?$"
    );
    /**
     * "dull any number of active [Element] Backups you control. When you do so, [payoff]" —
     * 12-010C Warrior and 14-003R Illua, whose payoff is scaled by the number dulled (see
     * {@link #PER_BACKUP_DULLED}). Groups: {@code elem} (optional), {@code sub}.
     */
    static final Pattern DULL_ANY_NUMBER_BACKUPS_WHEN_DO_SO = Pattern.compile(
        "(?i)^dull\\s+any\\s+number\\s+of\\s+active\\s+" +
        "(?:(?<elem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?Backups\\s+you\\s+control[.!]?\\s+" +
        "When\\s+you\\s+do\\s+so,\\s+(?<sub>.+)$", Pattern.DOTALL
    );
    /**
     * "dull N active Forwards you control. When you do so, choose 1 Forward[ …]. Deal it damage equal
     * to the total power of the Forwards you dulled due to this ability." — 26-064R Ignis. Groups:
     * {@code n}, {@code choose} (the choose sentence, with its period).
     */
    static final Pattern DULL_N_FORWARDS_DAMAGE_TOTAL_POWER = Pattern.compile(
        "(?i)^dull\\s+(?<n>\\d+)\\s+active\\s+Forwards\\s+you\\s+control[.!]?\\s+When\\s+you\\s+do\\s+so,\\s+"
            + "(?<choose>choose\\s+1\\s+Forward(?:\\s+opponent\\s+controls)?[.!])\\s+"
            + "Deal\\s+it\\s+damage\\s+equal\\s+to\\s+the\\s+total\\s+power\\s+of\\s+the\\s+Forwards\\s+you\\s+"
            + "dulled\\s+due\\s+to\\s+this\\s+ability[.!]?$"
    );
    /** "3000 damage / +3000 power for each Backup you dulled due to this ability"; groups {@code amt}, {@code unit}. */
    static final Pattern PER_BACKUP_DULLED = Pattern.compile(
        "(?i)(?<amt>\\d+)\\s+(?<unit>damage|power)\\s+for\\s+each\\s+Backup\\s+you\\s+dulled\\s+due\\s+to\\s+this\\s+ability"
    );
    /** {@link #PER_BACKUP_DULLED} as the whole payoff, and only damage — 12-010C Warrior. Group {@code amt}. */
    static final Pattern PER_BACKUP_DULLED_DAMAGE_ALONE = Pattern.compile(
        "(?i)^choose\\s+1\\s+Forward(?:\\s+opponent\\s+controls)?\\.\\s+Deal\\s+it\\s+(?<amt>\\d+)\\s+damage\\s+for\\s+each\\s+" +
        "Backup\\s+you\\s+dulled\\s+due\\s+to\\s+this\\s+ability[.!]?$"
    );
    /**
     * "reveal any number of [kind] from your hand. When you do so, [payoff scaled per card]" —
     * 19-080R Vivi. Groups: {@code spec} (the kind, read by {@code revealKindFilter}), {@code sub}.
     */
    static final Pattern REVEAL_ANY_FROM_HAND_WHEN_DO_SO = Pattern.compile(
        "(?i)^reveal\\s+any\\s+number\\s+of\\s+(?<spec>.+?)\\s+from\\s+your\\s+hand[.!]?\\s+" +
        "When\\s+you\\s+do\\s+so,\\s+(?<sub>.+)$", Pattern.DOTALL
    );
    /** "2000 damage for each card you revealed"; groups {@code amt}, {@code unit}. */
    static final Pattern PER_CARD_REVEALED = Pattern.compile(
        "(?i)(?<amt>\\d+)\\s+(?<unit>damage|power)\\s+for\\s+each\\s+card\\s+you\\s+revealed"
    );
    /**
     * "reveal any number of [kind] from your hand. When you reveal N or more, [effect]. In
     * addition, when you reveal M or more, [effect]." — 12-089C Dragoon. Groups: {@code spec},
     * {@code n1}/{@code sub1}, {@code n2}/{@code sub2}.
     */
    static final Pattern REVEAL_ANY_FROM_HAND_THRESHOLDS = Pattern.compile(
        "(?i)^reveal\\s+any\\s+number\\s+of\\s+(?<spec>.+?)\\s+from\\s+your\\s+hand[.!]?\\s+" +
        "When\\s+you\\s+reveal\\s+(?<n1>\\d+)\\s+or\\s+more,\\s+(?<sub1>.+?[.!])\\s+" +
        "In\\s+addition,\\s+when\\s+you\\s+reveal\\s+(?<n2>\\d+)\\s+or\\s+more,\\s+(?<sub2>.+)$", Pattern.DOTALL
    );
    /** The kind a reveal-any-number names: "[Element] cards" or "Job X or Card Name Y". */
    static final Pattern REVEAL_KIND = Pattern.compile(
        "(?i)^(?:(?<elem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+cards?" +
        "|Job\\s+(?<job>.+?)\\s+or\\s+Card\\s+Name\\s+(?<name>.+))$"
    );
    /**
     * Matches "[You may] discard 1 Job [X] [from your hand][.]" — a discard of one card carrying
     * the named Job.
     *
     * <p>Both halves are optional because the corpus prints all four combinations, and spelling
     * them out is what reaches the six "you may discard 1 Job …" printings: the Chaos cycle
     * (14-018C, 14-048C, 14-076C, 14-104C), 24-104R Mog (VI) and 29-112C Raz. Without the
     * "you may" alternative their opening clause did not parse, so the "When you do so, …"
     * sequence parser declined and the whole ability fell through to whichever later parser
     * matched its second sentence — the three Chaos cards with a target clause resolved that
     * clause with no discard demanded at all, and the other three did nothing.
     *
     * <p>{@code group("optional")} is non-null for the "you may" spelling, which is what decides
     * whether the discard is offered or required.
     */
    static final Pattern DISCARD_JOB_FROM_HAND = Pattern.compile(
        "(?i)^(?<optional>you\\s+may\\s+)?discard\\s+1\\s+Job\\s+(?<job>.+?)" +
        "(?:\\s+from\\s+your\\s+hand)?[.!]?$"
    );
    /** Matches "You may discard 1 &lt;element&gt; card" — player may optionally discard a card matching the element. */
    static final Pattern DISCARD_ELEMENT_FROM_HAND = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?discard\\s+1\\s+(?<element>Multi-Element|Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+card(?:\\s+from\\s+your\\s+hand)?[.!]?$"
    );
    /** Matches "Your opponent randomly discards N card(s) [from his/her/their hand]". Group 1 = count. */
    static final Pattern OPPONENT_RANDOM_DISCARD = Pattern.compile(
        "(?i)Your\\s+opponent\\s+randomly\\s+discards?\\s+(\\d+)\\s+cards?" +
        "(?:\\s+from\\s+(?:his/her|his|her|their)\\s+hand)?[.!]?"
    );
    /**
     * Matches "Your opponent draws N card(s), then randomly discards M card(s)".
     * Group 1 = draw count, Group 2 = discard count.
     */
    static final Pattern OPPONENT_DRAW_THEN_RANDOM_DISCARD = Pattern.compile(
        "(?i)Your\\s+opponent\\s+draws?\\s+(\\d+)\\s+cards?[,.]?\\s+then\\s+randomly\\s+discards?\\s+(\\d+)\\s+cards?[.!]?"
    );
    /**
     * 11-035R Setzer: "Each player randomly discards 1 card from their hand. Then, any player who
     * discards a Category VI card, draws 1 card."
     *
     * <p>Both players are hit and both may be paid, so neither the opponent-discard family above
     * nor the self-discard one can express it: the payoff is per player and settled by what that
     * player's own roll turned up.
     * <ul>
     *   <li>Group {@code count}    — cards each player discards</li>
     *   <li>Group {@code category} — the category a discarded card must carry to earn the draw</li>
     *   <li>Group {@code draw}     — cards that player then draws</li>
     * </ul>
     */
    static final Pattern EACH_PLAYER_RANDOM_DISCARD_THEN_CATEGORY_DRAW = Pattern.compile(
        "(?i)^Each\\s+player\\s+randomly\\s+discards?\\s+(?<count>\\d+)\\s+cards?" +
        "(?:\\s+from\\s+(?:their|his\\s*/\\s*her|his|her)\\s+hand)?[.!]\\s*" +
        "Then,?\\s+any\\s+player\\s+who\\s+discard(?:s|ed)?\\s+a\\s+" +
        "Category\\s+(?<category>[^\\s,]+)\\s+card,?\\s+draws?\\s+(?<draw>\\d+)\\s+cards?[.!]?\\s*$",
        Pattern.DOTALL
    );
    /**
     * "Skip your opponent's &lt;phase&gt; in their next turn." — 16-037R Babus names both Main
     * Phases, 6-127L Hraesvelgr the Attack Phase, and those are the whole family.
     *
     * <p>Anchored at the front but not the back, because both printings put the clause first in an
     * option that continues with a second sentence — Hraesvelgr's goes on "Remove the top 5 cards
     * of your deck from the game.", which has a reader of its own and was resolving <em>instead</em>
     * of this while the skip went unread. The caller hands the remainder back to {@code parse} and
     * requires both halves, so an option is only claimed when the whole of it is understood.
     *
     * <p>Group {@code phases} carries the named phases verbatim for the caller to read; splitting
     * the two Main Phases here would lose which of them a future single-phase printing meant.
     */
    static final Pattern SKIP_OPPONENT_PHASES_NEXT_TURN = Pattern.compile(
        "(?i)^Skip\\s+your\\s+opponent'?s?\\s+(?<phases>(?:Main\\s+Phase\\s+[12]|Attack\\s+Phase)" +
        "(?:\\s+and\\s+(?:Main\\s+Phase\\s+[12]|Attack\\s+Phase))*)\\s+in\\s+(?:their|his/her|his|her)\\s+next\\s+turn[.!]?\\s*"
    );

    /** Matches "Your opponent draws N card(s)." — simple opponent draw with no followup. */
    static final Pattern OPPONENT_DRAW = Pattern.compile(
        "(?i)Your\\s+opponent\\s+draws?\\s+(\\d+)\\s+cards?[.!]?$"
    );
    /**
     * Matches "Your opponent selects N [condition] [element] [type] [of cost C or less/more]
     * they control [sep] followup".
     * <ul>
     *   <li>Group {@code count}     — number of cards the opponent must select</li>
     *   <li>Group {@code condition} — optional state filter</li>
     *   <li>Group {@code element}   — optional element filter</li>
     *   <li>Group {@code targets}   — card type(s)</li>
     *   <li>Group {@code cost}      — optional cost threshold</li>
     *   <li>Group {@code costcmp}   — {@code less} or {@code more}; both are inclusive of {@code cost}</li>
     *   <li>Group {@code excludeelem} — optional "other than &lt;Element&gt;[ or &lt;Element&gt;]"</li>
     *   <li>Group {@code perdamage} — optional "for every N points of damage you have received",
     *       which multiplies {@code count} at resolution time (19-106H Sin)</li>
     *   <li>Group {@code asmany}   — present when "(select as many as possible)" follows: the
     *       opponent selects min(count, eligible), even behind "up to"</li>
     *   <li>Group {@code upto}      — present when the count is a ceiling ("up to N"), which lets
     *       the opponent hand over fewer than it names, unless {@code asmany} follows</li>
     *   <li>Group {@code followup}  — action applied to the selected card(s)</li>
     * </ul>
     *
     * <p>"Up to N" is admitted, but only behind a lookahead, because the same opening belongs to a
     * family with the opposite meaning: {@link #OPP_SELECTS_UP_TO_N_FORWARDS_BREAK_REST}, where the
     * opponent's picks are the ones that <em>survive</em> and the sweep takes everything else
     * (25-092C Cloud of Darkness). Both say "your opponent selects up to 2 Forwards they control";
     * what separates them is the sentence after it, so that is what the guard reads — a followup
     * putting "all … other than the selected" into the Break Zone is not this pattern's. Getting
     * this wrong does not fail safe: it breaks exactly the Forwards the card says are spared.
     *
     * <p>The guard is a backstop rather than the primary defence. That parser is dispatched well
     * ahead of this one in all three chains, and the ordering is what actually decides the case;
     * the lookahead is here so a future reordering cannot silently invert a board sweep.
     *
     * <p>A bare count is untouched by the lookahead — it applies only when "up to" is present — so
     * every printing this pattern already read is matched exactly as before.
     */
    /**
     * "Your opponent selects up to 2 Forwards they control and up to 1 Backup they control (select
     * as many as possible). Put them into the Break Zone." — 27-101L Sin, the only printing in the
     * corpus asking for two selections of different types, each with a count of its own.
     *
     * <p>Kept apart from {@link #OPPONENT_SELECTS_PATTERN} rather than folded into it, because that
     * pattern carries exactly one count and one type set. Its separator alternative admits " and ",
     * so the three other printings that say "selects 1 Character they control <b>and</b> dulls it"
     * are already handled there — that "and" joins a <em>verb</em>, not a second selection, and the
     * two readings need different shapes. Read ahead of it, so the half-reading cannot win.
     *
     * <p>Both counts are read before anything resolves. The card is one selection, so a Forward
     * broken before the Backup is picked would change the board the second pick is made from.
     */
    static final Pattern OPPONENT_SELECTS_TWO_TYPES = Pattern.compile(
        "(?i)^Your\\s+opponent\\s+selects?\\s+" +
        "(?<upto1>up\\s+to\\s+)?(?<count1>\\d+)\\s+(?<type1>Forwards?|Backups?|Monsters?|Characters?)\\s+" +
        "(?:they|he/she|he|she)\\s+controls?\\s+and\\s+" +
        "(?<upto2>up\\s+to\\s+)?(?<count2>\\d+)\\s+(?<type2>Forwards?|Backups?|Monsters?|Characters?)\\s+" +
        "(?:they|he/she|he|she)\\s+controls?" +
        "\\s*(?<asmany>\\(select\\s+as\\s+many\\s+as\\s+possible\\))?" +
        "[.]\\s*(?<followup>.+)",
        Pattern.DOTALL
    );
    /**
     * A <em>second</em> selection clause riding in {@link #OPPONENT_SELECTS_PATTERN}'s followup —
     * 27-101L Sin's "up to 2 Forwards they control <b>and up to 1 Backup they control</b> (select as
     * many as possible). Put them into the Break Zone."
     *
     * <p>Two selections of different types and different sizes is a shape that pattern cannot
     * express: it reads the first, the "and" hands the rest to the followup, and the Break Zone arm
     * finds the final sentence there and resolves — having quietly dropped the Backup. Detecting it
     * is what lets the parser decline instead, leaving the card visibly unread rather than half
     * done.
     */
    static final Pattern OPPONENT_SELECTS_TRAILING_SELECTION = Pattern.compile(
        "(?i)^up\\s+to\\s+\\d+\\s+(?:Forwards?|Backups?|Characters?|Monsters?)\\s+" +
        "(?:they|he/she|he|she)\\s+controls?"
    );
    static final Pattern OPPONENT_SELECTS_PATTERN = Pattern.compile(
        "(?i)^Your\\s+opponent\\s+selects?\\s+" +
        "(?:(?<upto>up\\s+to\\s+)(?!.*other\\s+than\\s+the\\s+selected))?" +
        "(?<count>\\d+)\\s+" +
        "(?:(?<condition>dull|damaged|attacking|blocking|active)\\s+)?" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<targets>(?:Forwards?|Backups?|Characters?|Monsters?)(?:\\s+(?:and/or|or|and)\\s+(?:Forwards?|Backups?|Characters?|Monsters?))?)" +
        // "of the highest cost they control" — 27-068R Prompto, the only printing here that names a
        // superlative rather than a number. The ceiling is not on the card; it is whatever is
        // dearest on their board when this resolves, so it is carried as the
        // COST_SUPERLATIVE_HIGHEST sentinel and read at resolution time.
        "(?:\\s+of\\s+(?:cost\\s+(?<cost>\\d+)\\s+or\\s+(?<costcmp>less|more)" +
            "|the\\s+(?<highest>highest)\\s+cost))?" +
        // "other than Light or Dark" — 16-129L Chaos, the only printing in this family to exclude
        // an Element. It narrows what the opponent may offer rather than what the effect then does,
        // so it has to reach the selection: filtering the picks afterwards would let them hand over
        // a Forward the card says they cannot, and leave the effect with nothing.
        "(?:\\s+other\\s+than\\s+(?<excludeelem>(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
            "(?:\\s+(?:and|or)\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*))?" +
        "\\s+(?:they|he/she|he|she)\\s+controls?" +
        "(?:\\s+for\\s+every\\s+(?<perdamage>\\d+)\\s+points?\\s+of\\s+damage\\s+you\\s+have\\s+received)?" +
        "\\s*(?<asmany>\\(select\\s+as\\s+many\\s+as\\s+possible\\))?" +
        "(?:[.]\\s*|\\s+and\\s+)" +
        "(?<followup>.+)",
        Pattern.DOTALL
    );
    /**
     * Ardyn 8-068L: "Your opponent selects 1 Character he/she controls. He/she may put it into the
     * Break Zone. If he/she does so, [CardName] cannot block this turn."
     *
     * <p>Must precede {@link #OPPONENT_SELECTS_PATTERN} in every dispatch chain. That one matches
     * this text too — its {@code followup} group swallows all three remaining sentences and its
     * {@code FOLLOWUP_PUT_TO_BREAK_ZONE} check then finds "put it into the Break Zone" inside them —
     * and it would resolve as a <em>forced</em> break with the block restriction dropped entirely,
     * turning the opponent's option into the printing card's unconditional removal effect.
     * <ul>
     *   <li>Group {@code count}   — number of Characters selected</li>
     *   <li>Group {@code targets} — card type(s) the opponent selects from</li>
     *   <li>Group {@code card}    — the card that cannot block; checked against the carrier's name</li>
     * </ul>
     */
    /**
     * Ardyn 28-002R: "If that player doesn't put 1 Character they control into the Break Zone,
     * [CardName] deals that player 1 point of damage."
     *
     * <p>"That player" is the turn player, named by the trigger this effect hangs off — a Main
     * Phase 1 trigger that fires on both players' turns — so the chooser and the recipient are the
     * same seat and it may be either side of the table. That is what separates it from the
     * opponent-selects family, whose chooser is always the resolving player's opponent.
     * Groups: {@code count}, {@code targets}, {@code card}, {@code amount}.
     */
    static final Pattern TURN_PLAYER_BREAKS_OR_TAKES_DAMAGE = Pattern.compile(
        "(?i)^If\\s+that\\s+player\\s+doesn'?t\\s+put\\s+(?<count>\\d+)\\s+" +
        "(?<targets>Forwards?|Backups?|Monsters?|Characters?)\\s+" +
        "(?:they|he\\s*/\\s*she|he|she)\\s+controls?\\s+into\\s+the\\s+Break\\s+Zone,\\s+" +
        "(?<card>.+?)\\s+deals\\s+that\\s+player\\s+(?<amount>\\d+)\\s+points?\\s+of\\s+damage[.!]?$",
        Pattern.DOTALL
    );
    /**
     * 12-069H Borghen: "Your opponent selects 1 Forward in their Break Zone. Your opponent adds it
     * to their hand."
     *
     * <p>The opponent-selects family's Break Zone member, and the only one whose pool is not the
     * board: {@link #OPPONENT_SELECTS_PATTERN} requires "they control" and so cannot reach it.
     * Both halves of the sentence name the opponent — they pick, and the card goes to
     * <em>their</em> hand — which is what makes this a gift rather than the removal the rest of
     * the family is.
     * <ul>
     *   <li>Group {@code count}   — how many they select</li>
     *   <li>Group {@code targets} — the card type(s) they may select from</li>
     * </ul>
     */
    static final Pattern OPPONENT_SELECTS_FROM_OWN_BZ_TO_HAND = Pattern.compile(
        "(?i)^Your\\s+opponent\\s+selects?\\s+(?<count>\\d+)\\s+" +
        "(?<targets>Forwards?|Backups?|Monsters?|Characters?|Summons?|cards?)\\s+" +
        "in\\s+(?:their|his\\s*/\\s*her|his|her)\\s+Break\\s+Zone[.!]\\s*" +
        "(?:Your\\s+opponent|They|He\\s*/\\s*She|He|She)\\s+adds?\\s+(?:it|them)\\s+" +
        "to\\s+(?:their|his\\s*/\\s*her|his|her)\\s+hand[.!]?\\s*$",
        Pattern.DOTALL
    );
    static final Pattern OPP_SELECTS_MAY_BREAK_ELSE_SELF_CANNOT_BLOCK = Pattern.compile(
        "(?i)^Your\\s+opponent\\s+selects?\\s+(?<count>\\d+)\\s+" +
        "(?<targets>Forwards?|Backups?|Characters?|Monsters?)\\s+" +
        "(?:they|he\\s*/\\s*she|he|she)\\s+controls?[.!]\\s*" +
        "(?:They|He\\s*/\\s*She|He|She)\\s+may\\s+put\\s+it\\s+into\\s+the\\s+Break\\s+Zone[.!]\\s*" +
        "If\\s+(?:they|he\\s*/\\s*she|he|she)\\s+(?:does|do)\\s+so,\\s+" +
        "(?<card>.+?)\\s+cannot\\s+block\\s+this\\s+turn[.!]?$",
        Pattern.DOTALL
    );
    /**
     * Matches both variants of the "opponent puts attacking Forward to Break Zone" effect:
     * <ul>
     *   <li>"Opponent puts 1 attacking Forward into the Break Zone."</li>
     *   <li>"Your opponent puts 1 attacking Forward he/she controls into the Break Zone."</li>
     * </ul>
     * The second variant is the precise reprint; both resolve identically — the opponent
     * chooses one of their own matching Forwards and sends it to the Break Zone. "from his field"
     * is 2-041H Doctor Cid's spelling of "he controls".
     */
    static final Pattern OPPONENT_PUTS_FORWARD_TO_BREAK_ZONE_PATTERN = Pattern.compile(
        "(?i)(?:Your\\s+)?[Oo]pponent\\s+puts?\\s+(?<count>\\d+)\\s+" +
        "(?:(?<condition>dull|damaged|attacking|blocking|active)\\s+)?" +
        "(?<targets>Forwards?|Characters?)" +
        "(?:\\s+(?:he|she|they)(?:\\s*/\\s*(?:he|she|they))?\\s+controls?" +
        "|\\s+from\\s+(?:his|her|their)(?:\\s*/\\s*(?:his|her|their))?\\s+field)?" +
        "\\s+into\\s+the\\s+Break\\s+Zone[.]?"
    );
    /**
     * Matches the compound EX Burst effect:
     * "Choose up to 1 Forward from your Break Zone of cost equal to or less than the damage you
     *  have been dealt. Return it to your hand. Your opponent selects 1 Forward of cost equal to
     *  or less than the damage you have been dealt and puts it into the Break Zone."
     */
    static final Pattern BZ_FWD_TO_HAND_OPP_FWD_TO_BZ_BY_DAMAGE = Pattern.compile(
        "(?i)Choose\\s+up\\s+to\\s+1\\s+Forward\\s+from\\s+your\\s+Break\\s+Zone\\s+of\\s+cost\\s+" +
        "equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+damage\\s+you\\s+have\\s+been\\s+dealt\\.\\s*" +
        "Return\\s+it\\s+to\\s+your\\s+hand\\.\\s*" +
        "Your\\s+opponent\\s+selects?\\s+1\\s+Forward\\s+of\\s+cost\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+" +
        "the\\s+damage\\s+you\\s+have\\s+been\\s+dealt\\s+and\\s+puts?\\s+it\\s+into\\s+the\\s+Break\\s+Zone\\.?"
    );
    /**
     * Matches "Your opponent puts the top N card(s) of his/her/their deck into the Break Zone
     * [. Draw M card(s)]".
     * <ul>
     *   <li>Group {@code count} — number of cards to mill; absent means 1 ("the top card")</li>
     *   <li>Group {@code draw}  — optional number of cards to draw afterward</li>
     * </ul>
     */
    static final Pattern OPPONENT_MILL_PATTERN = Pattern.compile(
        "(?i)Your\\s+opponent\\s+puts?\\s+" +
        "(?:the\\s+top\\s+(?:(?<count>\\d+)\\s+cards?|card)\\s+of" +
        "|(?<count2>\\d+)\\s+cards?\\s+from\\s+the\\s+top\\s+of)\\s+" +
        "(?:his/her|his|her|their)\\s+deck\\s+into\\s+the\\s+Break\\s+Zone" +
        "(?:[.!]?\\s*(?:You\\s+)?[Dd]raw\\s+(?<draw>\\d+)\\s+cards?[.!]?)?"
    );
    static final Pattern DIVIDE_DAMAGE_PATTERN = Pattern.compile(
            "(?i)Divide\\s+(?<amount>\\d+)\\s+damage\\b(?:.*?\\b(?<mode>equally)\\b)?"
    );
    /**
     * Matches the condition clause of "If &lt;cond&gt;, divide M damage among them [as you like|
     * equally] instead." — captures just {@code cond}; the alt amount is re-extracted separately
     * via {@link #DIVIDE_DAMAGE_PATTERN} against the same substring.
     */
    static final Pattern DIVIDE_DAMAGE_INSTEAD_COND = Pattern.compile(
            "(?i)^If\\s+(?<cond>.+?),\\s*(?=[Dd]ivide\\s+\\d+\\s+damage)"
    );
    /**
     * Matches "Divide N damage equally among all the Forwards/Backups/Characters [you control|
     * opponent controls][ (round up to the nearest 1000)]." — a blanket, no-choice variant of
     * the "Choose ... Divide N damage" pattern (e.g. Strago's "Grand Delta").
     * Groups: {@code amount}, {@code type}, {@code control}.
     */
    static final Pattern DIVIDE_DAMAGE_EQUALLY_AMONG_ALL = Pattern.compile(
            "(?i)^Divide\\s+(?<amount>\\d+)\\s+damage\\s+equally\\s+among\\s+all\\s+(?:the\\s+)?" +
            "(?<type>Forwards?|Backups?|Characters?)" +
            "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls|you\\s+control))?" +
            "(?:\\s*\\([^)]*\\))?[.!]?\\s*$"
    );
    /**
     * Matches "Your opponent puts the top N cards of his/her deck into the Break Zone.
     * If both [all] cards are of the same Element, draw M card(s)." — or "the same type", 8-055C
     * Selkie. Groups: {@code count}, {@code draw}, {@code attr} (Element or type).
     */
    static final Pattern OPPONENT_MILL_IF_SAME_ELEMENT_DRAW = Pattern.compile(
        "(?i)Your\\s+opponent\\s+puts?\\s+" +
        "(?:the\\s+top\\s+(?<count>\\d+)\\s+cards?\\s+of|(?<count2>\\d+)\\s+cards?\\s+from\\s+the\\s+top\\s+of)\\s+" +
        "(?:his/her|his|her|their)\\s+deck\\s+into\\s+the\\s+Break\\s+Zone[.!]?\\s+" +
        "If\\s+(?:both|all)\\s+(?:the\\s+)?cards?\\s+are\\s+of\\s+the\\s+same\\s+(?<attr>Element|type),?\\s+" +
        "draw\\s+(?<draw>\\d+)\\s+cards?[.!]?"
    );
    static final Pattern SELF_MILL_PATTERN = Pattern.compile(
        "(?i)Put\\s+the\\s+top\\s+(?:(?<count>\\d+)\\s+cards?|card)\\s+" +
        "of\\s+your\\s+deck\\s+into\\s+the\\s+Break\\s+Zone"
    );
    // =========================================================================================
    // Casting and playing from hand
    // =========================================================================================
    /**
     * "Cast 1 Summon [of cost N or less] from your hand without paying [its|the] cost[.
     * Then, return that Summon to your hand after use instead of putting it in the Break Zone.]"
     * Groups: {@code cost} — numeric cost cap or "X"; {@code returnToHand} — present for the
     * "return to hand after use" variant.
     *
     * <p>The cost cap also takes the counter-scaled wording "of cost equal to or less than the
     * number of [Name] Counters placed on [card]" (15-083L Rydia), captured as
     * {@code counterName}. That ceiling is only known at activation, so it resolves through the
     * same {@code xValue} channel as a literal "X" — {@code CardData.COST_AT_MOST_COUNTER_PATTERN}
     * is what makes the ability read its counter count into {@code xValue}.
     */
    static final Pattern CAST_SUMMON_FROM_HAND_FREE = Pattern.compile(
        "(?i)Cast\\s+1\\s+Summon" +
        "(?:\\s+of\\s+cost\\s+(?:(?<cost>\\d+|X)\\s+or\\s+less" +
            "|equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+number\\s+of\\s+" +
            "(?<counterName>.+?)\\s+Counters?\\s+placed\\s+on\\s+[^,.]+?))?" +
        "(?:\\s+other\\s+than\\s+(?<excludeelems>(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
            "(?:\\s+or\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*))?" +
        "\\s+from\\s+your\\s+hand\\s+without\\s+paying\\s+(?:its|the)\\s+cost[.!]?" +
        "(?<returnToHand>\\s*Then,?\\s+return\\s+that\\s+Summon\\s+to\\s+your\\s+hand\\s+after\\s+use" +
        "\\s+instead\\s+of\\s+putting\\s+it\\s+in\\s+the\\s+Break\\s+Zone[.!]?)?"
    );
    /**
     * "Randomly reveal 1 card from your hand. If it is a Summon, you may cast it without paying the cost."
     */
    static final Pattern RANDOM_REVEAL_HAND_CAST_IF_SUMMON_FREE = Pattern.compile(
        "(?i)Randomly\\s+reveal\\s+1\\s+card\\s+from\\s+your\\s+hand[.!]?\\s+" +
        "If\\s+it\\s+is\\s+a\\s+Summon,?\\s+you\\s+may\\s+cast\\s+it\\s+without\\s+paying\\s+(?:its|the)\\s+cost[.!]?"
    );
    /**
     * "Cast a Summon from your hand. The cost required to cast it is reduced by N (it cannot become 0)."
     * Group {@code amount} — the reduction amount.
     *
     * <p>Both quantifier wordings appear: action abilities say "Cast a Summon", while the auto
     * ability on 5-047C says "cast 1 Summon" (its "you may" is consumed by the trigger parse).
     *
     * <p>The lookahead after {@code amount} keeps this off abilities that qualify the reduction
     * further — "reduced by 3 <em>and can be paid using CP of any Element</em>" is a distinct
     * effect with its own handling. Since this matcher runs with {@code find()}, without the
     * lookahead it would match those texts too and silently drop the extra clause.
     */
    static final Pattern CAST_SUMMON_FROM_HAND_DISCOUNTED = Pattern.compile(
        "(?i)Cast\\s+(?:a|1)\\s+Summon\\s+from\\s+your\\s+hand[.!]?\\s+" +
        "The\\s+cost\\s+required\\s+to\\s+cast\\s+it\\s+is\\s+reduced\\s+by\\s+(?<amount>\\d+)" +
        "(?!\\s+and\\b)" +
        "(?:\\s*\\(it\\s+cannot\\s+become\\s+0\\))?[.!]?"
    );
    /**
     * The qualified sibling {@link #CAST_SUMMON_FROM_HAND_DISCOUNTED} steps aside for — 16-123L
     * Meia: "Cast 1 Summon from your hand. The cost required to cast it is reduced by 3 and can be
     * paid using CP of any Element (it cannot become 0). Remove that Summon from the game after use
     * instead of putting it in the Break Zone."
     *
     * <p>Anchored end to end: the any-Element permission and the removal rider both belong to the
     * one cast, so a text carrying anything further is left unread rather than cast without it.
     * Groups: {@code amount} — the reduction; {@code rfg} — present when the removal rider is.
     */
    static final Pattern CAST_SUMMON_FROM_HAND_DISCOUNTED_ANY_ELEMENT = Pattern.compile(
        "(?i)Cast\\s+(?:a|1)\\s+Summon\\s+from\\s+your\\s+hand[.!]?\\s+" +
        "The\\s+cost\\s+required\\s+to\\s+cast\\s+it\\s+is\\s+reduced\\s+by\\s+(?<amount>\\d+)\\s+" +
        "and\\s+can\\s+be\\s+paid\\s+using\\s+CP\\s+of\\s+any\\s+Element" +
        "(?:\\s*\\(it\\s+cannot\\s+become\\s+0\\))?[.!]?" +
        "(?<rfg>\\s+Remove\\s+that\\s+Summon\\s+from\\s+the\\s+game\\s+after\\s+use\\s+" +
        "instead\\s+of\\s+putting\\s+it\\s+(?:in|into)\\s+the\\s+Break\\s+Zone[.!]?)?"
    );
    /**
     * "Search for 1 Forward that costs N CP more than the Forward put into the Break Zone and play
     * it onto the field." (11-136S Cloud) and "Search for 1 Forward with the same name as the
     * Forward you put into the Break Zone and play it onto the field." (4-094R Magic Pot) — a
     * search keyed off the Forward paid as the ability's cost.
     *
     * <p>The trailing "You can only use this ability during your …" sentence is admitted and
     * ignored: the activation gate enforces it before the effect is ever reached.
     * Groups: {@code more} — the cost step (Cloud); absent means same name (Magic Pot).
     */
    static final Pattern SEARCH_FORWARD_KEYED_TO_BZ_COST_FORWARD = Pattern.compile(
        "(?i)Search\\s+for\\s+1\\s+Forward\\s+" +
        "(?:that\\s+costs\\s+(?<more>\\d+)\\s+CP\\s+more\\s+than|with\\s+the\\s+same\\s+name\\s+as)\\s+" +
        "the\\s+Forward\\s+(?:you\\s+)?put\\s+into\\s+the\\s+Break\\s+Zone\\s+" +
        "and\\s+play\\s+it\\s+onto\\s+the\\s+field[.!]?" +
        "(?:\\s+You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+during\\s+your\\s+[^.]+[.!]?)?"
    );
    /**
     * "Search for 1 [Element] Summon [of cost N or less | with a cost of N or less] and cast it
     * without paying [its|the] cost. If you do not cast it, put the Summon into the Break Zone.
     * [If you cast a Summon of cost M or more with this ability, put [Self] into the Break Zone.]"
     *
     * <p>The Element is optional: 2-142R Lenne searches any Summon at all, where the three other
     * printings of this sentence name one. So is the trailing self-break, which only Lenne prints —
     * it is read here rather than left to the sentence splitter because it asks about the cost of
     * the Summon this very search cast, which is knowable only from inside the search.
     *
     * <p>Groups: {@code element} — optional element name; {@code cost} — optional numeric cost cap;
     * {@code selfbreakcost} / {@code selfname} — the threshold and the card the rider breaks.
     */
    static final Pattern SEARCH_AND_CAST_SUMMON_FREE_PATTERN = Pattern.compile(
        "(?i)search\\s+for\\s+1\\s+(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?Summon" +
        "(?:\\s+(?:of\\s+cost|with\\s+a\\s+cost\\s+of)\\s+(?<cost>\\d+)\\s+or\\s+less)?" +
        "\\s+and\\s+cast\\s+it\\s+without\\s+paying\\s+(?:its|the)\\s+cost[.!]?" +
        "(?:\\s+If\\s+you\\s+do\\s+not\\s+cast\\s+it,\\s+put\\s+the\\s+Summon\\s+into\\s+the\\s+Break\\s+Zone[.!]?)?" +
        "(?:\\s+If\\s+you\\s+cast\\s+a\\s+Summon\\s+of\\s+cost\\s+(?<selfbreakcost>\\d+)\\s+or\\s+more\\s+" +
        "with\\s+this\\s+ability,\\s+put\\s+(?<selfname>.+?)\\s+into\\s+the\\s+Break\\s+Zone[.!]?)?"
    );
    /**
     * Matches the "each player may" opening of "each player may play 1 … from their hand onto the
     * field" — 28-051R Black Cat, the corpus's only instance.
     *
     * <p>Two jobs, which is why it ends in a zero-width lookahead at "play". It keeps
     * {@link #PLAY_FROM_HAND_PATTERN} off the text: that pattern resolves a single play and runs
     * under {@code find()}, so it would match from "play 1 Character…" onward and quietly do the
     * controller's half while dropping the opponent's. And because the match ends exactly where
     * "play" begins, the tail is the ordinary single-player wording and can be handed straight to
     * that same pattern, so both readings share one set of filter groups.
     */
    static final Pattern EACH_PLAYER_MAY_PLAY_FROM_HAND = Pattern.compile(
        "(?i)each\\s+player\\s+may\\s+(?=play\\b)"
    );
    /**
     * "[play 1 … from your hand onto the field [dull].] If its cost is N or more/less, [effect]"
     * — 16-089H Zack. Anchored end to end; the play sentence is read by
     * {@link #PLAY_FROM_HAND_PATTERN} and the effect by {@code parse()}.
     * Groups: {@code play}, {@code cost}, {@code cmp}, {@code rest}.
     */
    /**
     * "play … from your hand onto the field …." followed by riders about the card played — 26-098L
     * Lightning ("At the end of the turn, return it to its owner's hand.") and 14-019R Red XIII ("If
     * it leaves the field for any reason, remove it from the game instead. At the end of the turn,
     * remove it from the game."). The play sentence may carry a parenthesised aside before its stop
     * ("(you can play a Forward of any Element)."). Group {@code play} is read by PlayFromHand;
     * {@code riders} is only ever these sentences, since the group is anchored to the end.
     */
    /** "forming a party with [partner] and attacking" inside a play sentence — 26-098L Lightning. */
    static final Pattern FORMING_PARTY_AND_ATTACKING = Pattern.compile(
        "(?i)\\bforming\\s+a\\s+party\\s+with\\s+(?<partner>.+?)\\s+and\\s+attacking\\b");
    static final Pattern PLAY_FROM_HAND_WITH_RIDERS = Pattern.compile(
        "(?i)^(?<play>play\\s+[^.!]+?\\s+from\\s+your\\s+hand\\s+onto\\s+the\\s+field[^.!]*[.!])" +
        "(?<riders>(?:\\s*(?:If\\s+it\\s+leaves\\s+the\\s+field\\s+for\\s+any\\s+reason,\\s+remove\\s+it\\s+from\\s+the\\s+game\\s+instead" +
            "|At\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+(?:return\\s+it\\s+to\\s+its\\s+owner's\\s+hand" +
            "|remove\\s+it\\s+from\\s+the\\s+game))[.!]?)+)\\s*$"
    );
    static final Pattern PLAY_FROM_HAND_THEN_IF_ITS_COST = Pattern.compile(
        "(?i)^(?<play>play\\s+[^.!]+?\\s+from\\s+your\\s+hand\\s+onto\\s+the\\s+field(?:\\s+dull)?[.!])\\s*" +
        "If\\s+its\\s+cost\\s+is\\s+(?<cost>\\d+)\\s+or\\s+(?<cmp>more|less),\\s*(?<rest>[^.!]+[.!]?)$"
    );
    /**
     * "Play 1 … from your hand onto the field. When it enters the field, if it is [cond], [inner]."
     * — 16-051L Cecil. The hand-play twin of {@link #FOLLOWUP_PLAY_ONTO_FIELD_WHEN_ENTERS_CONDITIONAL},
     * whose Break Zone form 16-009C Samurai prints. Anchored. Groups {@code play}, {@code cond}
     * (read by {@code parseRevealCondition}), {@code inner}.
     */
    static final Pattern PLAY_FROM_HAND_THEN_WHEN_IT_ENTERS_IF = Pattern.compile(
        "(?is)^(?<play>play\\s+[^.!]+?\\s+from\\s+your\\s+hand\\s+onto\\s+the\\s+field(?:\\s+dull)?[.!])\\s*" +
        "When\\s+it\\s+enters\\s+(?:the\\s+)?field,?\\s+if\\s+it\\s+is\\s+(?<cond>[^,]+?),\\s*(?<inner>.+?)[.!]?\\s*$"
    );
    /**
     * 3-071H Chaos, Walker of the Wheel: "Choose 1 Forward opponent controls. Break it. If that
     * Forward is put into the Break Zone, your opponent may play 1 Forward from their hand onto the
     * field." Anchored end to end: the Choose chain read the last sentence through
     * {@link #PLAY_FROM_HAND_PATTERN}'s {@code find()}, which starts at "play" and drops "your
     * opponent may" — the caster played from their own hand on every cast, a drawback turned bonus.
     */
    static final Pattern BREAK_THEN_OPPONENT_MAY_PLAY_IF_BROKEN = Pattern.compile(
        "(?i)^Choose\\s+1\\s+Forward\\s+opponent\\s+controls\\.\\s+Break\\s+it\\.\\s+" +
        "If\\s+that\\s+Forward\\s+is\\s+put\\s+into\\s+the\\s+Break\\s+Zone,\\s+your\\s+opponent\\s+may\\s+" +
        "(?<play>play\\s+1\\s+[^.]+?\\s+from\\s+their\\s+hand\\s+onto\\s+the\\s+field)\\.?\\s*$"
    );
    static final Pattern PLAY_FROM_HAND_PATTERN = Pattern.compile(
        // "a Forward" as well as "1 Forward". The article is not a stylistic variant to be
        // tolerated -- it is the whole reason the excludeelem group below had never once
        // fired: all three printings that state an Element exclusion (Zargabaath 2-034R,
        // Shelke 2-035H, Ghis 2-126R) are worded "play a Forward of any Element except X",
        // so the group was written, wired through to the executor, and unreachable.
        "(?i)Play\\s+(?:1|an?)\\s+" +
        // Element(s) before any filter (e.g. "Ice" in "Play 1 Ice Forward"), "Multi-Element"
        // among them (30-100L Refia), which the hand filter reads through containsElement.
        "(?:(?<preelems>(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark|Multi-Element)" +
            "(?:\\s+or\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark|Multi-Element))*)\\s+)?" +
        "(?:" +
            // Bracket filter(s): [Job (x)] and/or [Card Name (x)]
            "(?<f1>\\[(?:Job|Card\\s+Name)\\s+\\([^)]+\\)\\])" +
            "(?:\\s+or\\s+(?<f2>\\[(?:Job|Card\\s+Name)\\s+\\([^)]+\\)\\]))?" +
            "\\s+" +
        "|" +
            // Written card name — stops at cost or "from your"
            "Card\\s+Name\\s+(?<cardname>.+?)\\s+(?=of\\s+cost|from\\s+(?:your|his/her|his|her|their)\\b|[.!])" +
        "|" +
            // Category filter: lookahead keeps the type in the targets group
            "Category\\s+(?<category>.+?)\\s+(?=Forwards?|Backups?|Monsters?|Characters?)" +
        "|" +
            // Written job OR card name: "Job X or Card Name Y" (no explicit type required). The count
            // may be printed again, "1 Job Ninja or 1 Card Name Ninja" (3-010R Gekkou): one card still.
            "Job\\s+(?<jobnmor>.+?)\\s+or\\s+(?:1\\s+)?Card\\s+Name\\s+(?<cnameor>\\S+(?:\\s+\\([^)]+\\))?)" +
        "|" +
            // Written job: lookahead keeps the type in the targets group
            "Job\\s+(?<jobnm>.+?)\\s+(?=Forwards?|Backups?|Monsters?|Characters?)" +
        "|" +
            // Written job with no explicit type (e.g. "Job Archfiend from your hand") — any character type
            "Job\\s+(?<jobnmonly>.+?)\\s+(?=of\\s+cost|from\\s+(?:your|his/her|his|her|their)\\b|other\\s+than)" +
        ")?" +
        // Type is optional when a card-name filter is present
        "(?<targets>Forwards?|Backups?|Monsters?|Characters?(?:\\s+Cards?)?)?" +
        "\\s*" +
        // Element exclusion: "of any Element except Ice [and Water] [and ]"
        "(?:of\\s+any\\s+Element\\s+except\\s+(?<excludeelem>" +
            "(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
            "(?:\\s+and\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*)\\s+(?:and\\s+)?)?" +
        "(?:" +
            // Dynamic cost: "of cost equal to or less than the number of X you control"
            "of\\s+cost\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+number\\s+of\\s+" +
            "(?<dynfilter>.+?)\\s+you\\s+control" +
        "|" +
            // Standard / two-value: "of cost N [or less|more|M]"
            "of\\s+cost\\s+(?<cost>\\d+|X)(?:\\s+or\\s+(?<costalt>less|more|\\d+))?" +
        ")?" +
        "\\s*" +
        // Exclusion
        "(?:other\\s+than\\s+Card\\s+Name\\s+(?<excludename>\\S+(?:\\s+\\([^)]+\\))?)\\s+)?" +
        "(?:with\\s+(?<trait>Warp)\\s+)?" +
        // Possessive is not a filter — it names whoever the effect is already resolving for.
        // "his/her|their" appears on the "your opponent may play 1 … from his/her hand" abilities
        // (1-060H Leon, 12-071R Shadow Lord), and those reach here with the execution context
        // already flipped to the opponent by AutoAbility.opponentMay, so the hand read is correct
        // without the parser knowing whose it is.
        "from\\s+(?:your|his/her|his|her|their)\\s+hand\\s+onto\\s+(?:the\\s+)?field" +
        // Dull modifier
        "(?:\\s+(?<dull>dull))?" +
        "[.!]?"
    );
    /**
     * "Play 1 [A] of cost N or less or 1 [B] of cost M or less from your hand onto the field." —
     * 29-067C Krile. Two filters, each with its own cost cap, offering one card between them.
     *
     * <p>Both halves must state a cost. 3-010R Gekkou's "1 Job Ninja or 1 Card Name Ninja of cost 4
     * or less" puts one cap after the pair, which {@link #PLAY_FROM_HAND_PATTERN}'s job-or-name arm
     * reads as covering both; splitting it here would lift the cap off the Job half. Anchored end to
     * end, with an action ability's use restriction tolerated at the tail. Groups {@code first},
     * {@code second}: each the filter alone, read again as its own single-card play.
     */
    static final Pattern PLAY_FROM_HAND_EITHER = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?play\\s+1\\s+(?<first>[^.!]+?\\s+of\\s+cost\\s+\\d+\\s+or\\s+(?:less|more))" +
        "\\s+or\\s+1\\s+(?<second>[^.!]+?\\s+of\\s+cost\\s+\\d+\\s+or\\s+(?:less|more))" +
        "\\s+from\\s+your\\s+hand\\s+onto\\s+the\\s+field[.!]?" +
        "(?:\\s+You\\s+can\\s+only\\s+use\\s+this\\s+ability\\b[^.!]*[.!]?)?\\s*$"
    );
    /**
     * "Play 1 Job Gullwings Forward from your hand onto the field or search for 1 Job Gullwings Forward
     * other than Card Name Yuna and add it to your hand." — 6-124L Yuna. Groups {@code play} and
     * {@code search}: one or the other, each a sentence of its own.
     */
    static final Pattern PLAY_FROM_HAND_OR_SEARCH = Pattern.compile(
        "(?i)^(?<play>play\\s+1\\s+[^.!]+?\\s+from\\s+your\\s+hand\\s+onto\\s+the\\s+field)" +
        "\\s+or\\s+(?<search>search\\s+for\\s+1\\s+[^.!]+?\\s+and\\s+add\\s+it\\s+to\\s+your\\s+hand)[.!]?$"
    );
    /**
     * Matches "play any number of [Job X] [type] from your hand onto [the] field", or "… of Card
     * Name X from your hand …" (B-036 Shinra Soldier).
     */
    static final Pattern PLAY_ANY_NUMBER_FROM_HAND_PATTERN = Pattern.compile(
        "(?i)(?:Then,?\\s+)?(?:you\\s+may\\s+)?[Pp]lay\\s+any\\s+number\\s+of\\s+" +
        "(?:Card\\s+Name\\s+(?<cardname>.+?)\\s+(?=from\\b)|(?:Job\\s+(?<jobnm>.+?)\\s+)?" +
        "(?<targets>Forwards?|Backups?|Monsters?|Characters?)?)" +
        "\\s*from\\s+your\\s+hand\\s+onto\\s+(?:the\\s+)?field[.!]?"
    );
    /**
     * "[Then,] you may play up to N &lt;filter&gt; from your hand onto the field." — 25-007R
     * Glenn. Group {@code rest} is the filter through the end, read as the single-card wording
     * N times over. Anchored end to end.
     */
    static final Pattern PLAY_UP_TO_N_FROM_HAND = Pattern.compile(
        "(?i)^(?:Then,?\\s+)?you\\s+may\\s+play\\s+up\\s+to\\s+(?<n>\\d+)\\s+" +
        "(?<rest>.+?\\s+from\\s+your\\s+hand\\s+onto\\s+the\\s+field(?:\\s+dull)?[.!]?)\\s*$"
    );
    /**
     * "search for … and add (it|them) to your hand. Then, you may play … from your hand onto the
     * field." — 25-007R Glenn, B-036 Shinra Soldier. The search parser took the first sentence
     * under {@code find()} and the play was dropped. Groups {@code search} and {@code play}; both
     * must parse.
     */
    static final Pattern SEARCH_TO_HAND_THEN_MAY_PLAY_FROM_HAND = Pattern.compile(
        "(?is)^(?<search>search\\s+for\\s+[^.]+?\\s+and\\s+add\\s+(?:it|them)\\s+to\\s+your\\s+hand)\\.\\s+" +
        "Then,\\s+(?<play>you\\s+may\\s+play\\s+[^.]+?\\s+from\\s+your\\s+hand\\s+onto\\s+the\\s+field(?:\\s+dull)?)[.!]?\\s*$"
    );

    // =========================================================================================
    // Deck search
    // =========================================================================================
    /**
     * Matches "Search for up to 1 Job [job] and up to 1 [Type] that don't share Elements, and add them to your hand."
     * Used by cards like Rydia that fetch one card from each of two overlapping pools with an element-disjointness constraint.
     */
    static final Pattern DUAL_SEARCH_JOB_AND_TYPE_DONT_SHARE_ELEMENTS = Pattern.compile(
        "(?i)search\\s+for\\s+up\\s+to\\s+1\\s+Job\\s+(?<job>.+?)(?=\\s+and\\s+up\\s+to\\b)" +
        "\\s+and\\s+up\\s+to\\s+1\\s+(?<type>Summon|Forward|Backup|Monster|Character)" +
        "\\s+that\\s+don.t\\s+share\\s+[Ee]lements,?\\s+and\\s+add\\s+them\\s+to\\s+your\\s+hand[.!]?"
    );
    /**
     * Matches "Search for up to 1 [half] and up to 1 [half] and play them onto the field", where
     * each half is either a card name or a type with an exact cost:
     * <ul>
     *   <li>"up to 1 Monster of cost 1 and up to 1 Monster of cost 2" — 11-124H Relm</li>
     *   <li>"up to 1 Card Name Kukki-Chebukki and up to 1 Card Name Makki-Chebukki" — 19-109H
     *       Cherukiki</li>
     * </ul>
     *
     * <p>Two searches of one deck in one sentence. Cannot go through {@link #SEARCH_DECK_PATTERN}:
     * that one describes a single pool, and on the name form it does something worse than dropping
     * the second half — its lazy name group runs straight through the conjunction and searches for
     * a card called "Kukki-Chebukki and up to 1 Card Name Makki-Chebukki", which matches nothing.
     *
     * <p>Groups per half: {@code name1} or ({@code type1}, {@code cost1}), and likewise for 2. The
     * halves are read independently rather than assumed alike — nothing in the phrasing pairs them,
     * and both printings happen to use the same form on both sides only by chance.
     */
    static final Pattern DUAL_SEARCH_PLAY_ONTO_FIELD = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?search\\s+for\\s+up\\s+to\\s+1\\s+" +
        "(?:Card\\s+Name\\s+(?<name1>.+?)" +
            "|(?<type1>Forwards?|Backups?|Monsters?|Characters?|Summons?)\\s+of\\s+cost\\s+(?<cost1>\\d+))" +
        "\\s+and\\s+up\\s+to\\s+1\\s+" +
        "(?:Card\\s+Name\\s+(?<name2>.+?)" +
            "|(?<type2>Forwards?|Backups?|Monsters?|Characters?|Summons?)\\s+of\\s+cost\\s+(?<cost2>\\d+))" +
        "\\s+and\\s+play\\s+them\\s+onto\\s+(?:the\\s+)?field[.!]?\\s*$"
    );
    /**
     * "Search for up to 1 [half] and up to 1 [half] and add them to your hand." — 12-126R Gawain's
     * Fire Job Knight and Water Job Knight, each "other than Card Name Gawain". Two searches of one
     * deck, as {@link #DUAL_SEARCH_PLAY_ONTO_FIELD}; each half is read again as a search of its own,
     * so it may carry any filter {@link #SEARCH_DECK_PATTERN} knows. A rider over the pair
     * (19-068R Rydia's "that don't share Elements") is not one of those. Groups: {@code first},
     * {@code second}.
     */
    static final Pattern DUAL_SEARCH_ADD_TO_HAND = Pattern.compile(
        "(?i)^(?:you\\s+may\\s+)?search\\s+for\\s+(?<first>up\\s+to\\s+1\\s+[^.,]+?)\\s+and\\s+" +
        "(?<second>up\\s+to\\s+1\\s+(?:(?!\\s+that\\s+don)[^.,])+?)\\s+and\\s+add\\s+them\\s+to\\s+your\\s+hand[.!]?\\s*$"
    );
    /**
     * "Search for up to 1 Card Name Gau of cost X and up to 1 Monster of cost X, play that Card
     * Name Gau onto the field and add that Monster to your hand." — 24-092R Gau. Two searches of
     * one deck, as {@link #DUAL_SEARCH_PLAY_ONTO_FIELD}, each half sent to its own place; the
     * second clause names the two halves back. Groups: {@code name}, {@code cost1}, {@code type},
     * {@code cost2}, and {@code name2}, {@code type2} for the clause that names them back.
     */
    static final Pattern DUAL_SEARCH_NAME_TO_FIELD_TYPE_TO_HAND = Pattern.compile(
        "(?i)^search\\s+for\\s+up\\s+to\\s+1\\s+Card\\s+Name\\s+(?<name>.+?)\\s+of\\s+cost\\s+(?<cost1>X|\\d+)\\s+" +
        "and\\s+up\\s+to\\s+1\\s+(?<type>Forward|Backup|Monster|Character)\\s+of\\s+cost\\s+(?<cost2>X|\\d+),\\s+" +
        "play\\s+that\\s+Card\\s+Name\\s+(?<name2>.+?)\\s+onto\\s+(?:the\\s+)?field\\s+and\\s+add\\s+that\\s+" +
        "(?<type2>Forward|Backup|Monster|Character)\\s+to\\s+your\\s+hand[.!]?\\s*$"
    );
    /**
     * Matches "Search for 2 [Element] Characters, 2 Category [X] Characters, or 1 of each,
     * each with a different cost, and add them to your hand."
     * Groups: {@code element}, {@code category}.
     */
    static final Pattern SEARCH_ELEMENT_OR_CATEGORY_CHARS_DIFF_COST = Pattern.compile(
        "(?i)Search\\s+for\\s+2\\s+(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Characters?,\\s+" +
        "2\\s+Category\\s+(?<category>\\S+)\\s+Characters?,\\s+or\\s+1\\s+of\\s+each,\\s+" +
        "each\\s+with\\s+a\\s+different\\s+cost,?\\s+and\\s+add\\s+them\\s+to\\s+your\\s+hand[.!]?"
    );
    /**
     * Matches "Search for N [Element] Summons each with a different cost and add them to your hand."
     * Groups: {@code count}, {@code element}.
     */
    static final Pattern SEARCH_N_ELEM_SUMMONS_DIFF_COST = Pattern.compile(
        "(?i)Search\\s+for\\s+(?<count>\\d+)\\s+" +
        "(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Summons?" +
        "\\s+each\\s+with\\s+a\\s+different\\s+cost\\s+and\\s+add\\s+them\\s+to\\s+your\\s+hand[.!]?"
    );
    /**
     * Matches a "You may" sitting at the very end of the text preceding a match — i.e. immediately
     * before the clause it makes optional.
     *
     * <p>Anchored with {@code $} on purpose. A search is optional only when the "you may" attaches
     * to the search itself; 12-106R Relm's "choose 1 Character … You may search for …" has one, but
     * an ability whose "you may" governs an earlier clause must not make a later mandatory search
     * skippable.
     */
    static final Pattern YOU_MAY_IMMEDIATELY_BEFORE = Pattern.compile("(?i)\\byou\\s+may\\s+$");
    /**
     * Followup used inside {@code tryParseChooseCharacter}: a deck search whose filter comes from
     * the card the player just chose rather than from the text.
     *
     * <ul>
     *   <li>12-106R Relm / 23-078C Alisaie — "search for 1 Character with the same name and add
     *       it to your hand" (filter: the chosen card's name)</li>
     *   <li>23-130H Luso — "search for 1 Job Standard Unit of the same Element as the chosen
     *       Character and add it to your hand" (filter: the chosen card's Element)</li>
     * </ul>
     *
     * <p>Cannot go through {@link #SEARCH_DECK_PATTERN}: every filter that pattern captures is
     * written in the text, but these are only known once a target has been chosen.
     *
     * <p>Groups: {@code count}, {@code job}, {@code category}, {@code searchtype},
     * {@code samename} / {@code sameelem} (exactly one is present, selecting which property is
     * copied off the chosen card), {@code destination}. Anchored end-to-end.
     */
    static final Pattern FOLLOWUP_SEARCH_MATCHING_CHOSEN = Pattern.compile(
        "(?i)^search\\s+for\\s+(?<count>\\d+)\\s+" +
        "(?:Job\\s+(?<job>[A-Za-z][A-Za-z\\s'\\-]*?)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?<searchtype>Forwards?|Backups?|Monsters?|Characters?|Summons?|cards?)?\\s*" +
        "(?:with\\s+the\\s+same\\s+(?<samename>name)" +
        "|of\\s+the\\s+same\\s+(?<sameelem>Element)\\s+as\\s+the\\s+chosen\\s+" +
        "(?:Character|Forward|Backup|Monster))" +
        "\\s+and\\s+(?<destination>add\\s+(?:it|them)\\s+to\\s+your\\s+hand" +
        "|play\\s+(?:it|them)\\s+onto\\s+the\\s+field)[.!]?$"
    );
    /**
     * "Select 1 Character with the same name in your Break Zone and add it to your hand." after a
     * "choose …" — 5-076C Botanist. The name is the chosen card's. Groups {@code count}, {@code type}.
     */
    static final Pattern FOLLOWUP_SELECT_SAME_NAME_IN_BZ = Pattern.compile(
        "(?i)^select\\s+(?<count>\\d+)\\s+(?<type>Forward|Backup|Monster|Character)s?\\s+with\\s+the\\s+same\\s+name" +
        "\\s+in\\s+your\\s+Break\\s+Zone\\s+and\\s+add\\s+(?:it|them)\\s+to\\s+your\\s+hand[.!]?$"
    );
    /** A "choose …" whose next sentence is {@link #FOLLOWUP_SELECT_SAME_NAME_IN_BZ}. */
    static final Pattern CHOSEN_NAME_IN_BZ_TO_HAND = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+select\\s+\\d+\\s+\\w+\\s+with\\s+the\\s+same\\s+name\\s+in\\s+your\\s+Break\\s+Zone\\b");
    /**
     * The "with different names" constraint on a multi-card search — 23-008H Zidane, 18-138S
     * Glauca, 22-067L Nacht.
     *
     * <p>Stripped out of the text before {\\link #SEARCH_DECK_PATTERN} reads it, rather than being
     * expressed there. The identity groups in that pattern are lazy {\\code .+?} runs bounded by a
     * lookahead, and "with different names" is not one of the words that stops them: Glauca was
     * searching for a job literally called "Captain with different names", which matches nothing,
     * and the Category arm has no such lookahead at all so Zidane did not parse. Lifting the phrase
     * off first fixes both arms at once and leaves the constraint as a flag the search can act on.
     */
    static final Pattern SEARCH_WITH_DIFFERENT_NAMES = Pattern.compile(
        "(?i)\\s+with\\s+different\\s+names\\b"
    );
    /**
     * The same rider on a choose header — "choose any number of Job Member of the Turks with
     * different names in your Break Zone" (15-140S Rufus, the one printing).
     *
     * <p>Lifted off before {@link #CHOOSE_CHARACTER_PATTERN} reads the header, for the reason
     * {@link #SEARCH_WITH_DIFFERENT_NAMES} is: that pattern's Job arm is a lazy run bounded by a
     * lookahead this phrase is not in, so it would read the rider as the tail of the Job name —
     * "Member of the Turks with different names", which no card has.
     */
    static final Pattern CHOOSE_WITH_DIFFERENT_NAMES = Pattern.compile(
        "(?i)\\s+with\\s+different\\s+names\\b"
    );
    /**
     * The "with a total cost of N or less" constraint on a multi-card search — 29-057L Luso.
     *
     * <p>Lifted off ahead of {@link #SEARCH_DECK_PATTERN} for the reason its two siblings above
     * are: the phrase sits between the filter and "and play them onto the field", where that
     * pattern expects the destination, so the whole search failed to parse rather than parsing
     * without the cap.
     *
     * <p>Not the same thing as that pattern's own cost clause. "Of cost 2 or less" is a
     * per-card filter and narrows the pool; this is an allowance spent across the picks
     * together, and every card the filter admits stays on offer until the budget cannot cover it.
     *
     * <p>Only where the search's destination follows it: 28-114L Rosa's second sentence carries
     * the phrase on its play from hand, which is not this search's to spend.
     */
    static final Pattern SEARCH_WITH_TOTAL_COST = Pattern.compile(
        "(?i)\\s+with\\s+a\\s+total\\s+cost\\s+of\\s+(?<totalcost>\\d+)\\s+or\\s+less\\b" +
        "(?=\\s+and\\s+(?:play|add)\\b)"
    );
    /**
     * "with a total cost of N or less" on a play from hand — 28-114L Rosa's "play up to 2 Category
     * IV Forwards with a total cost of 4 or less from your hand". Read by
     * {@code ActionResolverHand.tryParsePlayUpToNFromHand}, which spends it across the plays.
     */
    static final Pattern PLAY_WITH_TOTAL_COST = Pattern.compile(
        "(?i)\\s+with\\s+a\\s+total\\s+cost\\s+of\\s+(?<totalcost>\\d+)\\s+or\\s+less\\b"
    );
    /** A per-card "of cost" clause; see {@code ActionResolverHand.tryParsePlayUpToNFromHand}. */
    static final Pattern OF_COST_CLAUSE = Pattern.compile("(?i)\\bof\\s+cost\\b");
    /** The " from your hand" a budgeted play's per-card cost clause is placed ahead of. */
    static final Pattern FROM_YOUR_HAND = Pattern.compile("(?i)\\s+from\\s+your\\s+hand\\b");
    /**
     * The followup "If it is a Card Name X, also &lt;effect&gt;." after a search, where "it" is the
     * card found — 29-093L Meia. Read by the search parser rather than handed to {@code parse()},
     * whose find() parsers claimed "gain 《C》" out of it and paid it on any find.
     *
     * <p>Groups {@code name} and {@code effect}.
     */
    static final Pattern SEARCH_FOLLOWUP_IF_FOUND_NAMED_ALSO = Pattern.compile(
        "(?i)^If\\s+it\\s+is\\s+(?:an?\\s+)?Card\\s+Name\\s+(?<name>[^,.]+?),\\s+also\\s+(?<effect>.+?)\\s*$"
    );
    /**
     * The "each of a different Element" constraint on a multi-card search — 1-135L Golbez.
     *
     * <p>Lifted off before {@link #SEARCH_DECK_PATTERN} reads the text, for exactly the reason
     * {@link #SEARCH_WITH_DIFFERENT_NAMES} is: the phrase sits between the cost clause and the
     * destination, where that pattern expects "and play them onto the field", so Golbez did not
     * parse at all. The leading comma is part of the printed phrase and comes off with it, and so
     * does a closing one: 24-111H Lucio's "Job Warrior of the Crystal, each of a different Element,
     * and add them" otherwise left "Warrior of the Crystal," as the Job, and the search found nothing.
     */
    static final Pattern SEARCH_EACH_OF_A_DIFFERENT_ELEMENT = Pattern.compile(
        "(?i),?\\s+each\\s+of\\s+a\\s+different\\s+Element\\b,?"
    );
    /**
     * The "each with a different cost" constraint — 12-033R Snow's "search for 2 Card Name Serah,
     * each with a different cost, and add them to your hand", lifted off with both its commas for
     * the reason {@link #SEARCH_EACH_OF_A_DIFFERENT_ELEMENT} is. The searches that print it of a
     * Summon or of two pools have parsers of their own ({@link #SEARCH_N_ELEM_SUMMONS_DIFF_COST}).
     */
    static final Pattern SEARCH_EACH_WITH_A_DIFFERENT_COST = Pattern.compile(
        "(?i),?\\s+each\\s+with\\s+a\\s+different\\s+cost\\b,?"
    );
    /**
     * The "each of a different Element and cost" constraint — 11-061L Yuna, the one printing that
     * constrains a search two ways at once.
     *
     * <p>Must be lifted off ahead of {@link #SEARCH_EACH_OF_A_DIFFERENT_ELEMENT}, which is a prefix
     * of it: that one takes ", each of a different Element" and leaves "and cost" standing where
     * the destination clause belongs, so the search stops parsing rather than parsing with half a
     * constraint.
     */
    static final Pattern SEARCH_EACH_OF_A_DIFFERENT_ELEMENT_AND_COST = Pattern.compile(
        "(?i),?\\s+each\\s+of\\s+a\\s+different\\s+Element\\s+and\\s+cost\\b"
    );
    /**
     * A two-type search that states the same cost twice, once per type — "1 Forward of cost 1 or
     * Monster of cost 1" (13-043C Stiltzkin, the only printing that spells it that way; the
     * Re-069C reprint of the same card says "1 Forward or Monster of cost 1" and already parses).
     *
     * <p>Collapsed to the reprint's wording before {@link #SEARCH_DECK_PATTERN} reads the text, for
     * the reason {@link #SEARCH_WITH_DIFFERENT_NAMES} is lifted off: that pattern carries one cost
     * clause, after the type union, so the first "of cost N" sat where the union has to be and the
     * whole search failed to match. Only the equal-cost case is rewritten — two different costs
     * would mean something the single cost clause cannot express, and the text stays unparsed.
     *
     * <p>Groups: {@code first} / {@code second} — the two card types; {@code cost1} / {@code cost2}
     * — the cost each of them states.
     */
    static final Pattern SEARCH_REPEATED_PER_TYPE_COST = Pattern.compile(
        "(?i)\\b(?<first>Forwards?|Backups?|Monsters?|Summons?|Characters?)\\s+of\\s+cost\\s+(?<cost1>\\d+)" +
        "\\s+or\\s+(?<second>Forwards?|Backups?|Monsters?|Summons?|Characters?)\\s+of\\s+cost\\s+(?<cost2>\\d+)\\b"
    );
    /**
     * The "their auto-abilities will not trigger" rider that can follow a search or a play —
     * 1-135L Golbez, and in the singular 22-058H Qator Bashtar and 20-045C Botanist.
     *
     * <p>Read by the search parser rather than left to the trailing-clause chain, because it has to
     * take effect <em>before</em> the cards it silences reach the field, and a trailing clause runs
     * after. Left unread it was silently dropped: the sentence still parsed, and four Forwards
     * arrived firing everything they print.
     */
    static final Pattern AUTO_ABILITIES_WILL_NOT_TRIGGER = Pattern.compile(
        "(?i)\\s*(?:Their|Its|The)\\s+auto[- ]abilit(?:y|ies)\\s+will\\s+not\\s+trigger[.!]?\\s*"
    );
    /**
     * "Search for 1 Card Name X or [Type] and add it to your hand." — 11-053H Doned, a card named X or
     * any card of the type. {@link #SEARCH_DECK_PATTERN} takes "Marche or" as the name and Monster as
     * a type it must also be. Anchored; groups {@code name}, {@code type}.
     */
    static final Pattern SEARCH_NAMED_CARD_OR_TYPE_TO_HAND = Pattern.compile(
        "(?i)^search\\s+for\\s+1\\s+Card\\s+Name\\s+(?<name>(?:(?!\\s+or\\s+)[^,.])+)\\s+or\\s+" +
        "(?<type>Forward|Backup|Monster|Summon)\\s+and\\s+add\\s+it\\s+to\\s+your\\s+hand[.!]?$"
    );
    static final Pattern SEARCH_DECK_PATTERN = Pattern.compile(
        // "for" is optional: 11-058H Bel Dat is the corpus's only "search 1 …" wording, every other
        // search text says "search for". The leading \b is what makes dropping it safe — "Research"
        // ends in "search", and the Chadley cards ("place 2 Research Counters") would otherwise be
        // one word away from matching.
        "(?i)\\bSearch\\s+(?:for\\s+)?(?<upto>up\\s+to\\s+)?(?<count>\\d+)\\s+" +
        // Element(s) that precede the job/name filter (e.g. "Fire Job Knight")
        "(?:(?<preelems>(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
            "(?:\\s+or\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*)\\s+)?" +
        "(?:" +
            // Bracket card name: [Card Name (name)]
            "(?<bracketname>\\[Card\\s+Name\\s+\\([^)]+\\)\\])\\s+" +
        "|" +
            // Bracket job: [Job (name)]
            "(?<bracketjob>\\[Job\\s+\\([^)]+\\)\\])\\s+" +
        "|" +
            // "Card Name X [Type] or Job Y" — OR logic; must come before plain Card Name alternative
            "Card\\s+Name\\s+(?<cnamejobnmor>.+?)" +
            "(?:\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?|card))?" +
            "\\s+(?:and/)?or\\s+Job\\s+(?<jobnmcnameor>.+?)" +
            "(?=\\s+of\\s+cost|\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?|card)\\b|\\s+other\\b|\\s+and\\b)\\s*" +
        "|" +
            // "Card Name X with Job Y" — the one identity phrase that is a conjunction rather than
            // a union: the card named X that also carries the Job Y (20-075L and 28-032H Cecil
            // want the Paladin Cecil, not any Cecil and not any Paladin; 4-054L Onion Knight the
            // Sage one). Must precede the plain card-name alternative, whose lazy group ran to the
            // trailing "and" and took the whole phrase as a name — a search for a card called
            // "Cecil with Job Paladin".
            "Card\\s+Name\\s+(?<cnamewithjob>.+?)\\s+with\\s+Job\\s+(?<jobwithcname>.+?)" +
            "(?=\\s+of\\s+cost|\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?|card)\\b|\\s+other\\b|\\s+and\\b)\\s*" +
        "|" +
            // "Card Name A[, Card Name B][, or Card Name C]" — several names, OR'd together. Must
            // precede the single-name alternative, whose lazy group would otherwise run to the
            // trailing "and" and take the whole list as one (unmatchable) name.
            //
            // A "Job Y" term may sit anywhere in the list ("Card Name Chloe, Job Chocobo or Card
            // Name Chocobo" — Billy 29-048C); splitCardNameAndJobList sorts the two kinds out.
            // Admitting it here rather than in a fourth union alternative keeps the two-term
            // shapes on the alternatives above, which are tried first and already handle them.
            //
            // The count may be printed again for each, "1 Card Name Faris or 1 Card Name Lenna"
            // (3-059H King Tycoon, 2-063R Paine): one card still.
            "Card\\s+Name\\s+(?<cardnames>.+?(?:(?:\\s*,\\s*|\\s+(?:and/)?or\\s+)(?:1\\s+)?(?:Card\\s+Name|Job)\\s+.+?)+)" +
            "(?=\\s+of\\s+cost|\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?|card)\\b|\\s+other\\b|\\s+and\\b)" +
            "\\s+" +
        "|" +
            // Written card name without brackets — ends at type word, "of cost", or "and"
            // (2-016R Palom puts a comma ahead of the "and").
            "Card\\s+Name\\s+(?<cardname>.+?)" +
            "(?=\\s+of\\s+cost|\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?|card)\\b|\\s+other\\b|,?\\s+and\\b)" +
            ",?\\s+" +
        "|" +
            // "Category X [Type] and/or Job Y" — OR logic. Must precede the plain Category
            // alternative below: that one's lazy group cannot stop at "FFL" here, because the
            // "or Job Warrior of Light Forwards" left over fits nothing later in the pattern, so
            // it backtracks and swallows the whole phrase as the category name. The search then
            // looks for a category literally called "FFL Forwards or Job Warrior of Light" and
            // finds nothing — 12-099R Sarah (FFL) searching an empty result.
            "Category\\s+(?<catjobor>.+?)" +
            "(?:\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?|card))?" +
            "\\s+(?:and/)?or\\s+Job\\s+(?<jobcator>.+?)" +
            "(?=\\s+of\\s+cost|\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?|card)\\b|\\s+other\\b|\\s+and\\b)\\s*" +
        "|" +
            // Category filter — lookahead keeps the type word in the targets group
            "Category\\s+(?<category>.+?)\\s+" +
            "(?=Forwards?|Backups?|Monsters?|Summons?|Characters?|card\\b)" +
        "|" +
            // "Job X [Type] or Card Name Y" — OR logic; must come before plain Job alternative
            "Job\\s+(?<jobnmor>.+?)" +
            "(?:\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?|card))?" +
            "\\s+(?:and/)?or\\s+Card\\s+Name\\s+(?<cnameor>.+?)" +
            "(?=\\s+of\\s+cost|\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?|card)\\b|\\s+other\\b|\\s+and\\b)\\s*" +
        "|" +
            // Written job — lookahead keeps the type word, "of cost", "other than", Category, or
            // "and" ahead.
            //
            // Deliberately does NOT stop at an element word. 19 job names contain one — "Warrior
            // of Light", "Dark Knight", "Oracle of Light" — and every search text in the corpus
            // that reads "Job … <Element> <Type>" is one of those names, not a job plus an element
            // filter. Stopping at the element truncated "Warrior of Light" to "Warrior of" and the
            // search matched nothing (7-114H Sarah, 5-123H Aria). An element stated before the job
            // is a separate group (preelems) and is unaffected.
            "Job\\s+(?<jobnm>.+?)(?=" +
            "\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?|card)\\b" +
            "|\\s+of\\s+cost\\b|\\s+other\\b|\\s+Category\\b|\\s+and\\b)\\s*" +
        ")?" +
        // Optional Category filter following a Job filter (e.g. "Job Standard Unit Category FFCC")
        "(?:Category\\s+(?<catafterjob>\\S+)\\s+)?" +
        // "Multi-Element" is a pseudo-element meaning "prints more than one", and reaches the deck
        // scan as an ordinary element filter — CardData.containsElement resolves it. Admitted only
        // here and not in preelems, which exists to hold elements stated ahead of a Job or Card
        // Name filter, a place no printing states this one. Without it 12-066C Vaigali and 19-037R
        // Wol left "Multi-Element" sitting where the type word was expected and did not parse at
        // all.
        "(?:(?<elements>(?:Multi-Element|Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
            "(?:\\s+or\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*)\\s+)?" +
        "(?<targets>(?:Forwards?|Backups?|Monsters?|Summons?|Characters?)(?:\\s+or\\s+(?:Forwards?|Backups?|Monsters?|Summons?|Characters?))*|cards?)?\\s*" +
        // "with <Keyword>" names a trait the searched card must carry. Warp was the only one for a
        // long time (21-046C Cid (II), 26-055H Fina) and the group was named for it; 23-035H White
        // Tiger l'Cie Nimbus searches "1 Forward with Brave", which is the same sentence about a
        // different keyword. Anything outside this list is left to the type/identity groups.
        "(?:with\\s+(?<withtrait>Warp|Brave|Haste|First\\s+Strike|Back\\s+Attack))?\\s*" +
        "(?:\\s+other\\s+than\\s+a(?:n)?\\s+(?<excludetype>Forward|Backup|Monster|Summon|Character))?\\s*" +
        // The trailing \s* completes this group's own "of cost" lookahead: without it the space the
        // lookahead stopped in front of was left unconsumed, the cost clause could not start, and
        // the group backtracked to the "and" instead — taking "Cyan of cost 3 or less" as a name.
        // No printing states the exclusion before a cost, so this path had never fired.
        "(?:\\s+other\\s+than\\s+Card\\s+Name\\s+(?<excludename>.+?)(?=\\s+of\\s+cost|\\s+and\\b))?\\s*" +
        // "of cost X" is the 《X》 the ability was paid with, not a printed number (25-051L Rem).
        // Without this alternative the whole cost clause failed to match and the Job group
        // backtracked straight across it, searching for a job called "Class Zero Cadet of cost X".
        "(?:of\\s+cost\\s+(?:(?<cost>\\d+)(?:\\s+or\\s+(?<costcmp>less|more|\\d+))?" +
            "|(?<costx>X)(?:\\s+or\\s+(?<costxcmp>less|more))?)\\s*)?" +
        // The name exclusion may follow the cost as well as precede it — "of cost X other than
        // Card Name Rem" (25-051L). Only the element exclusion below was accepted after a cost, so
        // this order left "other than Card Name Rem" with nothing to match and the whole clause
        // backtracked away. Read into the same filter as the group above; the two orders are the
        // same sentence.
        "(?:\\s+other\\s+than\\s+Card\\s+Name\\s+(?<excludename2>.+?)(?=\\s+and\\b))?\\s*" +
        // "other than Light and Dark" as well as "... or Dark": both name a set to exclude, and
        // only "or" was accepted, so 7-114H Sarah (FFL)'s Job group backtracked across the
        // exclusion and searched for a job called "Warrior of Light Forward of cost 4 or less
        // other than Light and".
        // "Multi-Element" is admitted here as well as in the positive filter above, and for the same
        // reason: CardData.containsElement resolves the pseudo-element, so the deck scan's ordinary
        // exclusion does the right thing once the pattern lets the phrase through. 22-111L Raegen is
        // the corpus's only search that states it, and without this his "search for 1 Forward of
        // cost 4 or less other than Multi-Element and play it onto the field" fell past this pattern
        // to a matcher that read the bare "play it onto the field" as playing Raegen himself.
        "(?:\\s+other\\s+than\\s+(?<excludeelem>(?:Multi-Element|Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
            "(?:\\s+(?:and|or)\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*))?\\s*" +
        // "and of power N or less" — 29-005L Cloud, the corpus's only search with a power
        // threshold. Sits behind the cost clause because that is the printed order ("of cost 2 or
        // less and of power 5000 or less"), and its leading "and" is optional so a power-only
        // wording would read too. Without this the clause was left over where the destination was
        // expected, the whole pattern failed, and the sentence fell through to a parser that
        // replayed the source card out of the Break Zone instead of searching at all.
        "(?:(?:and\\s+)?of\\s+power\\s+(?<power>\\d+)(?:\\s+or\\s+(?<powercmp>less|more))?\\s*)?" +
        // The comma before the destination clause. 29-005L prints "…of power 5000 or less, and
        // play it onto the field"; every earlier text ran straight into the "and", so a bare comma
        // was enough on its own to fail the whole match.
        ",?\\s*and\\s+" +
        "(?<destination>" +
            // The searcher's choice — 3-012L Zack. Ahead of the arm below, which reads its head.
            "add\\s+it\\s+to\\s+your\\s+hand\\s+or\\s+play\\s+it\\s+onto\\s+(?:the\\s+)?field(?:\\s+dull)?" +
            "|add\\s+it\\s+to\\s+your\\s+hand" +
            "|add\\s+them\\s+to\\s+your\\s+hand" +
            // "play it TO onto the field" — 25-045C Chocobo prints a stray "to", and the
            // optional group is the whole of what admits it. No other text in the corpus reads
            // that way, so nothing else can reach this arm through it.
            "|play\\s+it\\s+(?:to\\s+)?onto\\s+(?:the\\s+)?field(?:\\s+dull)?" +
            "|play\\s+them\\s+onto\\s+(?:the\\s+)?field(?:\\s+dull)?" +
            "|put\\s+it\\s+on\\s+top\\s+of\\s+(?:your|its\\s+owner's)\\s+deck" +
            "|put\\s+it\\s+under\\s+the\\s+top\\s+card\\s+of\\s+(?:your|its\\s+owner's)\\s+deck" +
            "|put\\s+it\\s+into\\s+(?:the\\s+)?Break\\s+Zone" +
            "|put\\s+them\\s+into\\s+(?:the\\s+)?Break\\s+Zone" +
        ")" +
        "[.!]?"
    );

    // =========================================================================================
    // Opponent reveals; reveal-clause fragments
    // =========================================================================================
    /**
     * Matches "Your opponent reveals N cards from their hand. Select 1 card among them.
     * Your opponent discards this card." (14-035C Don Corneo, the only card in the corpus with
     * this shape.)
     *
     * <p>Kept distinct from {@link #OPPONENT_REVEAL_HAND_PATTERN}, which shows the <em>whole</em>
     * hand: here the opponent chooses which N to expose, so the ability user only ever selects
     * from cards the opponent was willing to show. Routing this text at the whole-hand pattern
     * would make the card strictly stronger than printed.
     */
    static final Pattern OPPONENT_REVEAL_N_SELECT_ONE_DISCARD_PATTERN = Pattern.compile(
        "(?i)Your\\s+opponent\\s+(?:shows?|reveals?)\\s+(?<count>\\d+)\\s+cards?\\s+from\\s+" +
        "(?:his/her|his|her|their)\\s+hand[.!]?\\s+" +
        "Select\\s+1\\s+card\\s+among\\s+them[.!]?\\s+" +
        "Your\\s+opponent\\s+discards\\s+this\\s+card[.!]?"
    );
    /** Matches "Your opponent shows/reveals his/her/their hand". */
    static final Pattern OPPONENT_REVEAL_HAND_PATTERN = Pattern.compile(
        "(?i)Your\\s+opponent\\s+(?:shows?|reveals?)\\s+(?:his/her|his|her|their)\\s+hand[.!]?"
    );
    /**
     * Matches "Choose 1 Forward. Reveal the top card of your deck. If the revealed card's
     * CP cost is an even number, [eveneffect]. Add the revealed card to your hand.
     * If the revealed card's CP cost is an odd number, [oddeffect]. Add the revealed card to your hand."
     */
    static final Pattern CHOOSE_FWD_REVEAL_COST_PARITY_PATTERN = Pattern.compile(
        "(?i)^Choose\\s+1\\s+Forward[.!]?\\s+" +
        "Reveal\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "If\\s+the\\s+revealed\\s+card's\\s+CP\\s+cost\\s+is\\s+an?\\s+even\\s+number,\\s+" +
        "(?<eveneffect>.+?)[.!]?\\s+Add\\s+the\\s+revealed\\s+card\\s+to\\s+your\\s+hand[.!]?\\s+" +
        "If\\s+the\\s+revealed\\s+card's\\s+CP\\s+cost\\s+is\\s+an?\\s+odd\\s+number,\\s+" +
        "(?<oddeffect>.+?)[.!]?\\s+Add\\s+the\\s+revealed\\s+card\\s+to\\s+your\\s+hand[.!]?$",
        Pattern.DOTALL
    );
    /**
     * 11-035R Setzer's Slots: "Reveal the top card of your deck. If the revealed card's CP cost is
     * an odd number, [odd]. If the revealed card's CP cost is an even number, [even]." — the
     * standalone twin of {@link #CHOOSE_FWD_REVEAL_COST_PARITY_PATTERN}, which reads the same
     * parity test under a "Choose 1 Forward" header and an "Add the revealed card to your hand"
     * trailer that this printing does not carry.
     *
     * <p>Anchored end to end and written with both orders, because Setzer prints odd first and
     * nothing says the next printing will. Both halves are captured so the parser can require
     * each to parse before claiming either: the odd half is a sweep and the even half a compound,
     * and half of this ability read as the whole of it is how the sweep came to run unconditionally
     * in the first place.
     */
    static final Pattern REVEAL_COST_PARITY_EFFECTS = Pattern.compile(
        "(?i)^Reveal\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck[.!]\\s*" +
        "If\\s+the\\s+revealed\\s+card's\\s+CP\\s+cost\\s+is\\s+an?\\s+(?<first>odd|even)\\s+number,\\s*" +
        "(?<firsteffect>.+?)[.!]\\s*" +
        "If\\s+the\\s+revealed\\s+card's\\s+CP\\s+cost\\s+is\\s+an?\\s+(?<second>odd|even)\\s+number,\\s*" +
        "(?<secondeffect>.+?)[.!]?$",
        Pattern.DOTALL
    );
    /**
     * Anchored prefix that confirms the effect text is a deck-reveal ability.
     * Group {@code who} captures the deck owner phrase so callers can tell
     * whether it is the ability user's own deck or the opponent's.
     * The clauses themselves are iterated with {@link #REVEAL_CLAUSE_PATTERN}.
     */
    static final Pattern REVEAL_TOP_DECK_HEADER = Pattern.compile(
        "(?i)^\\s*Reveal\\s+the\\s+top\\s+card\\s+of\\s+" +
        "(?<who>opponent's|your)\\s+deck[.!]?"
    );
    /**
     * Iteratively matches each "If it is/has [cond], [action]" clause within a
     * reveal-top-deck effect text.
     * <ul>
     *   <li>Group {@code cond}   — full condition text (passed to {@link #parseRevealCondition}); absent
     *       from an "If not, [action]" clause, whose condition is the previous one failing</li>
     *   <li>Group {@code action} — full action text (card-op or standalone effect)</li>
     * </ul>
     * The lookahead stops each {@code action} capture before the next clause or end of text.
     */
    /** "When the revealed card's cost is …" — the cost-tiered reveal clause (10-072L). */
    static final Pattern REVEALED_CARD_COST_CLAUSE = Pattern.compile(
        "(?i)\\bWhen\\s+the\\s+revealed\\s+card's\\s+cost\\s+is\\b"
    );

    static final Pattern REVEAL_CLAUSE_PATTERN = Pattern.compile(
        // "When the revealed card's cost is 4 or 5, …" (10-072L Shantotto) is the same clause with
        // a cost condition; group {@code costkw} marks it so the condition is read as a cost.
        // "If not, …" (4-109H Hildibrand) is the clause before it, turned round; group {@code otherwise}.
        "(?:(?<otherwise>If\\s+not)|(?:If\\s+it\\s+(?:is|has)\\s+|When\\s+the\\s+revealed\\s+card's\\s+(?<costkw>cost)\\s+is\\s+)" +
        "(?<cond>[^,]+?))\\s*,\\s*(?<action>.+?)" +
        "(?=[.!]?\\s+(?:If\\s+it\\s+(?:is|has)|If\\s+not|When\\s+the\\s+revealed\\s+card's)\\b|[.!]?\\s*$)",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    /**
     * Matches "Put it/them into the Break Zone" — a forced send that bypasses
     * "cannot be broken" protections, unlike {@code FOLLOWUP_BREAK}.
     *
     * <p>The plural is the same sentence about a selection that took more than one card: 19-106H
     * Sin's count is a rate against the damage its controller has taken, so its printing says
     * "them". Read as singular only, that followup matched nothing and the ability resolved as the
     * unimplemented-followup log line with the selection already made.
     */
    static final Pattern FOLLOWUP_PUT_TO_BREAK_ZONE = Pattern.compile(
        "(?i)Put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone[.!]?"
    );
    /**
     * The same sentence, anchored at the start of the followup — what a "Choose N …" hands its
     * chosen cards straight to the Break Zone with, as opposed to merely mentioning the Break Zone
     * somewhere later on.
     *
     * <p>The anchor is what keeps three other shapes out, all of which say these words and none of
     * which mean this:
     * <ul>
     *   <li>17-109R Cúchulainn — "<b>At the beginning of the next Main Phase 1,</b> put it into the
     *       Break Zone", which is a delayed break and not this one;</li>
     *   <li>15-122L Mog (VI) and 25-089R Cagnazzo — "… return it to its owner's hand. If [condition],
     *       put it into the Break Zone <b>instead</b>", where the Break Zone is the alternative
     *       branch of a return, already read as one by the branch that handles it;</li>
     *   <li>27-092H Ultimecia — "You gain control of it. Then, if you don't pay …, put it into the
     *       Break Zone", where it is the price of not paying.</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_PUT_TO_BREAK_ZONE_PRIMARY = Pattern.compile(
        "(?i)^Put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone[.!]?$"
    );

    // =========================================================================================
    // Self power boosts
    // =========================================================================================
    /**
     * Matches "&lt;subject&gt; gains [+N power] [, traits] until end of turn" where the subject
     * may be a card name (checked against the source at runtime) rather than "it"/"they".
     * <ul>
     *   <li>Group {@code selfsubject} — the word(s) before "gains"</li>
     *   <li>Group {@code selfamount}  — optional numeric power amount</li>
     *   <li>Group {@code selftraits}  — optional traits string</li>
     * </ul>
     */
    static final Pattern SELF_POWER_BOOST = Pattern.compile(
        "(?i)(?<selfsubject>.+?)\\s+gains?\\s+" +
        "(?:\\+(?<selfamount>\\d+)\\s+[Pp]ower)?" +
        "(?<selftraits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * The other word order of {@link #SELF_POWER_BOOST}: "Until the end of the turn[,] &lt;subject&gt;
     * gains [+N power][, traits]." — the duration leads instead of trailing (Tidus 1-163L, whose
     * printed text omits the comma).
     *
     * <p>Anchored end to end, unlike {@code SELF_POWER_BOOST}, because {@code subject} would
     * otherwise run backwards across a preceding clause under {@code find()} and match sentences
     * this parser has no business claiming.
     * <ul>
     *   <li>Group {@code subject} — the word(s) before "gains", checked against the source</li>
     *   <li>Group {@code amount}  — optional numeric power amount</li>
     *   <li>Group {@code traits}  — optional traits string</li>
     * </ul>
     */
    static final Pattern SELF_BOOST_EOT_PREFIX = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,?\\s+" +
        "(?<subject>[^.]+?)\\s+gains?\\s+" +
        "(?:\\+(?<amount>\\d+)\\s+[Pp]ower)?" +
        "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "[.!]?\\s*$"
    );
    /**
     * Matches Tidus 1-163L's "Blitz Ace" second sentence: "&lt;subject&gt; can attack as many times
     * as your points of damage this turn." — a multi-attack permission whose count is the ability
     * user's own damage, read when the ability resolves.
     *
     * <p>Scoped to this wording rather than generalised. Tidus 29-105L carries the same idea as a
     * Damage-gated <em>field</em> ability ("as many times in the same turn as the points of damage
     * you have received"), which is continuous rather than resolved and does not belong on the
     * effect chain at all.
     */
    static final Pattern SELF_ATTACKS_PER_OWN_DAMAGE = Pattern.compile(
        "(?i)^(?<subject>[^.]+?)\\s+can\\s+attack\\s+as\\s+many\\s+times\\s+" +
        "as\\s+your\\s+points\\s+of\\s+damage\\s+this\\s+turn[.!]?\\s*$"
    );
    /**
     * Matches "if [CardName] has received N damage or more, draw M card(s)." —
     * the inner effect extracted from "At the end of each player's turn, …".
     * Groups: {@code cardname}, {@code damage}, {@code draw}.
     */
    static final Pattern IF_SELF_FWD_RECEIVED_DAMAGE_DRAW = Pattern.compile(
        "(?i)^if\\s+(?<cardname>.+?)\\s+has\\s+received\\s+(?<damage>\\d+)\\s+damage\\s+or\\s+more,\\s+" +
        "draw\\s+(?<draw>\\d+)\\s+cards?[.!]?\\s*$"
    );
    /**
     * Matches "if you have N or more cards in your hand, [subject] gains [+P power] [traits]
     * until end of turn[. If you have M or more cards, [subject] also gains +Q power until end of turn]."
     * Groups: {@code min1}, {@code subject}, {@code amount1}, {@code traits1}, {@code min2}, {@code amount2}.
     */
    static final Pattern IF_HAND_SIZE_SELF_BOOST = Pattern.compile(
        "(?i)if\\s+you\\s+have\\s+(?<min1>\\d+)\\s+or\\s+more\\s+cards?\\s+in\\s+your\\s+hand,\\s+" +
        "(?<subject>.+?)\\s+gains?\\s+" +
        "(?:\\+(?<amount1>\\d+)\\s+[Pp]ower)?" +
        "(?<traits1>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?" +
        "(?:\\s+If\\s+you\\s+have\\s+(?<min2>\\d+)\\s+or\\s+more\\s+cards?\\s+in\\s+your\\s+hand,\\s+" +
        ".+?also\\s+gains?\\s+\\+(?<amount2>\\d+)\\s+[Pp]ower\\s+" +
        "until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?)?"
    );
    /**
     * Matches "CardName gains +N power for each 《C》 you have until end of turn."
     * Groups: {@code subject}, {@code amount}.
     */
    static final Pattern SELF_POWER_BOOST_FOR_EACH_CRYSTAL = Pattern.compile(
        "(?i)(?<subject>.+?)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+[Pp]ower\\s+" +
        "for\\s+each\\s+《C》\\s+you\\s+have" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches the self-targeted "gains +N power for each [Element | Category X] [Type] you control"
     * boost in either word order:
     * <ul>
     *   <li>"Until the end of the turn, [Name] gains +N power for each Category XIII Character you
     *       control." — 19-136S Noel</li>
     *   <li>"[Name] gains +N power for each Earth Backup you control until the end of the turn."</li>
     * </ul>
     *
     * <p>The self-targeted twin of {@link #FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH}, which handles the
     * same counting clause when it lands on a chosen Forward instead of the source.
     *
     * <p>{@code subject} is checked against the source card by the parser, which is what keeps this
     * off a text naming some other card. Groups are doubled because a named group may not repeat
     * across alternatives: the {@code 2}-suffixed set belongs to the trailing-duration order.
     */
    static final Pattern SELF_POWER_BOOST_FOR_EACH_CONTROLLED = Pattern.compile(
        "(?i)(?:" +
            "^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,?\\s+" +
            "(?<subject>[^.,]+?)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+" +
            "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
            "(?:Category\\s+(?<category>\\S+)\\s+)?" +
            "(?<chartype>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control[.!]?\\s*$" +
        "|" +
            "^(?<subject2>[^.,]+?)\\s+gains?\\s+\\+(?<amount2>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+" +
            "(?:(?<element2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
            "(?:Category\\s+(?<category2>\\S+)\\s+)?" +
            "(?<chartype2>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control" +
            "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?\\s*$" +
        ")"
    );
    /**
     * Matches the self-targeted "gains +N power for each different Element among [Type] you control"
     * boost in either word order — 16-002H Ace.
     *
     * <p>Sibling of {@link #SELF_POWER_BOOST_FOR_EACH_CONTROLLED}, but the multiplier is a count of
     * distinct Elements rather than of cards, so it reads a different counting primitive. The two
     * are mutually exclusive: that one needs the counted type to follow "for each" directly.
     *
     * <p>Groups are doubled for the same reason as its sibling — a named group may not repeat
     * across alternatives; the {@code 2}-suffixed set belongs to the trailing-duration order.
     */
    static final Pattern SELF_POWER_BOOST_FOR_EACH_DISTINCT_ELEMENT = Pattern.compile(
        "(?i)(?:" +
            "^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,?\\s+" +
            "(?<subject>[^.,]+?)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+" +
            "different\\s+Elements?\\s+among\\s+" +
            "(?<chartype>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control[.!]?\\s*$" +
        "|" +
            "^(?<subject2>[^.,]+?)\\s+gains?\\s+\\+(?<amount2>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+" +
            "different\\s+Elements?\\s+among\\s+" +
            "(?<chartype2>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control" +
            "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?\\s*$" +
        ")"
    );
    /**
     * Matches "[subject] gains +N power until the end of the turn and activate [activateName]."
     * Groups: {@code subject}, {@code amount}, {@code activateName}.
     */
    static final Pattern SELF_POWER_BOOST_AND_ACTIVATE = Pattern.compile(
        "(?i)(?<subject>.+?)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+[Pp]ower\\s+" +
        "until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s+and\\s+activate\\s+" +
        "(?<activateName>.+?)[.!]?\\s*$"
    );
    /**
     * Matches "[CardName]'s power becomes the same as that Forward's power until the end of the turn."
     * Used as a secondary effect after choosing and removing a Forward from the Break Zone.
     * Group {@code name} — the card whose power is set (should match the source card).
     */
    static final Pattern SOURCE_POWER_BECOMES_SAME_AS_REMOVED_FORWARD = Pattern.compile(
        "(?i)(?<name>.+?)'s\\s+power\\s+becomes\\s+the\\s+same\\s+as\\s+that\\s+Forward's\\s+power" +
        "\\s+until\\s+the\\s+end\\s+of\\s+(?:the\\s+)?turn[.!]?\\s*$"
    );
    /**
     * Matches "[CardName]'s power becomes the same as your opponent's weakest Forward until the
     * end of the turn." Group {@code name} — the card whose power is set (should match the source card).
     */
    static final Pattern SOURCE_POWER_BECOMES_OPPONENT_WEAKEST_FORWARD = Pattern.compile(
        "(?i)(?<name>.+?)'s\\s+power\\s+becomes\\s+the\\s+same\\s+as\\s+your\\s+opponent's\\s+weakest\\s+Forward" +
        "\\s+until\\s+the\\s+end\\s+of\\s+(?:the\\s+)?turn[.!]?\\s*$"
    );
    /**
     * Matches "During this turn, if [CardName] deals damage to a Forward, double the damage instead."
     * Groups: {@code subject} — the card name.
     */
    static final Pattern DOUBLE_OUTGOING_DAMAGE_THIS_TURN = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+if\\s+(?<subject>.+?)\\s+deals?\\s+damage\\s+to\\s+a\\s+Forward," +
        "\\s+double\\s+the\\s+damage\\s+instead[.!]?"
    );
    /**
     * Matches "During this turn, if a Forward opponent controls is dealt damage, double the damage instead."
     */
    static final Pattern DOUBLE_OPPONENT_INCOMING_DAMAGE_THIS_TURN = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+if\\s+a\\s+Forward\\s+(?:your\\s+)?opponent\\s+controls\\s+" +
        "is\\s+dealt\\s+damage,\\s+double\\s+the\\s+damage\\s+instead[.!]?"
    );
    /**
     * Matches "If a Forward receives damage this turn, the damage increases by N instead."
     */
    static final Pattern ALL_FORWARD_INCOMING_DMG_INCREASE_THIS_TURN = Pattern.compile(
        "(?i)If\\s+a\\s+Forward\\s+receives\\s+damage\\s+this\\s+turn,\\s+the\\s+damage\\s+increases?\\s+by\\s+(?<amount>\\d+)(?:\\s+instead)?[.!]?"
    );
    /**
     * Matches "If [subject] deals damage to a Forward this turn, double the damage instead."
     * (Ninja-style variant — "this turn" appears at the end rather than "During this turn" at the start.)
     */
    static final Pattern DOUBLE_OUTGOING_DAMAGE_THIS_TURN_ALT = Pattern.compile(
        "(?i)If\\s+(?<subject>.+?)\\s+deals?\\s+damage\\s+to\\s+a\\s+Forward\\s+this\\s+turn,\\s+double\\s+the\\s+damage\\s+instead[.!]?"
    );

    // =========================================================================================
    // Choosing by cost or power; opening choices
    // =========================================================================================
    /**
     * Matches "Choose 1 Forward opponent controls with a cost inferior or equal to the number of
     * [Element] [Backups/Forwards] you control. [followup]"
     * Groups: {@code element} — element name; {@code cardtype} — "Backups" or "Forwards";
     *         {@code followup} — effect sentence(s) to apply to the chosen targets.
     *
     * <p>Takes "of cost" alongside "with a cost": Edea's reprint (Re-122L/2-099L) rewords the
     * original 2-099L's "with a cost inferior or equal to" as "of cost equal to or less than",
     * and the two printings are the same card.
     */
    static final Pattern CHOOSE_OPP_FWD_DYN_COST_BREAK = Pattern.compile(
        "(?i)Choose\\s+1\\s+Forward\\s+(?:your\\s+)?opponent\\s+controls\\s+(?:with\\s+a\\s+cost|of\\s+cost)\\s+" +
        "(?:inferior\\s+or\\s+equal\\s+to|equal\\s+or\\s+inferior\\s+to|equal\\s+to\\s+or\\s+(?:less\\s+than|inferior))\\s+" +
        "the\\s+number\\s+of\\s+(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+" +
        "(?<cardtype>Backups?|Forwards?)\\s+you\\s+control[.,]?\\s+(?<followup>.+)"
    );
    /**
     * Vincent 2-077L's Death Penalty: "Choose as many Forwards as you want with a total cost of N
     * or less. Break them."
     *
     * <p>The only field-target selection in the corpus bounded by a <em>sum</em> rather than a
     * count or a per-card ceiling, which is why it gets a pattern and a selection primitive of its
     * own instead of another parameter on the choose chain: nothing else could use them.
     * Group {@code max} — the budget the chosen Forwards' printed costs must not exceed.
     */
    static final Pattern CHOOSE_FORWARDS_TOTAL_COST_BREAK = Pattern.compile(
        "(?i)^Choose\\s+as\\s+many\\s+Forwards\\s+as\\s+you\\s+want\\s+with\\s+a\\s+total\\s+cost\\s+of\\s+"
        + "(?<max>\\d+)\\s+or\\s+less[.!]?\\s*Break\\s+them[.!]?$");
    /**
     * Gnash 7-057R: "Choose 1 Forward of cost 1 opponent controls or 1 Monster of cost 2 or less
     * opponent controls. Break it."
     *
     * <p>The corpus's only choice offered over two <em>alternative</em> target descriptions rather
     * than one description covering both. That is why it gets a pattern of its own instead of a
     * widening of the choose chain: every filter that chain carries is a conjunction narrowing a
     * single pool, and there is nowhere in it to say "either of these two pools" — a card type and a
     * cost ceiling that travel together, and a different pair beside them.
     *
     * <p>Groups {@code noun1}/{@code cost1}/{@code cmp1} and the {@code 2} suffixed trio describe
     * the two halves. Both halves are written out in full on the card, "opponent controls" and all,
     * and the pattern requires that rather than letting one half inherit from the other: a second
     * printing that dropped it would be describing a different choice.
     */
    static final Pattern CHOOSE_EITHER_COST_SPEC_BREAK = Pattern.compile(
        "(?i)^\\s*Choose\\s+1\\s+(?<noun1>Forward|Backup|Monster|Character)\\s+of\\s+cost\\s+" +
        "(?<cost1>\\d+)(?:\\s+or\\s+(?<cmp1>less|more))?\\s+(?:your\\s+)?opponent\\s+controls\\s+" +
        "or\\s+1\\s+(?<noun2>Forward|Backup|Monster|Character)\\s+of\\s+cost\\s+" +
        "(?<cost2>\\d+)(?:\\s+or\\s+(?<cmp2>less|more))?\\s+(?:your\\s+)?opponent\\s+controls[.!]?\\s+" +
        "Break\\s+it[.!]?\\s*$"
    );
    /**
     * Kefka 15-071H: "Divide all the Forwards opponent controls into N groups (You can make a group
     * of 0 Forwards). Your opponent selects 1 group among them. Put all the Forwards of the other
     * groups into the Break Zone."
     *
     * <p>Matched as one whole rather than three sentences because it is one decision made by two
     * players: the division only means anything alongside the selection that answers it, and the
     * removal only means anything alongside both. Group {@code groups} — how many groups the row is
     * divided into.
     *
     * <p>The parenthetical permitting an empty group is optional in the pattern and carries no
     * information the resolver needs — an empty group is what the dialog produces by default, and
     * nothing in the effect would forbid one if the reminder were absent.
     */
    /**
     * The opening "Choose N &lt;something&gt;." of an effect that must have a target, with the
     * described target in group {@code what}.
     *
     * <p>"Choose up to N" is excluded on purpose: choosing none is a legal choice there, so the
     * effect resolves whether or not anything is on the board.
     */
    static final Pattern OPENING_MANDATORY_CHOICE = Pattern.compile(
        "(?i)^Choose\\s+(?!up\\s+to\\b)\\d+\\s+(?<what>[^.!]*)[.!]");

    /**
     * The opening choice of {@link #OPENING_MANDATORY_CHOICE} naming something on the Stack
     * rather than a card in a zone. Matched against that pattern's {@code what}, so the ability
     * word has to be what the choice is <em>of</em> — a later mention of an ability cannot drag
     * a choice of Forwards onto the Stack.
     *
     * <p>Group {@code types} is filled for the ability spellings and feeds
     * {@link ActionResolver#parseAbilityTypeFilter}. The Summon alternatives leave it null: what
     * that choice can point at depends on the qualifier after it, which
     * {@link ActionResolver#stackCancelFilter} already reads. A Summon with no zone named is one on
     * the Stack ("Choose 1 Summon.", "Choose 1 Summon of cost 3 or less."); one in a Break Zone says so.
     */
    static final Pattern OPENING_CHOICE_ON_STACK = Pattern.compile(
        "(?i)^(?:(?<types>auto[- ]ability|action\\s+ability|special\\s+ability|ability)\\b"
        + "|Summon\\s+(?:targeting|choosing)\\b"
        + "|Summon(?:\\s+of\\s+cost\\s+\\d+\\s+or\\s+(?:less|more))?$)");

    /**
     * "Choose 1 card in your Damage Zone." (Ark 23-113R) — the one printing whose mandatory
     * choice is answered by the Damage Zone, which is empty until its owner has taken damage.
     *
     * <p>Its own pattern rather than a {@code zone} alternative in
     * {@link #CHOOSE_CHARACTER_PATTERN}: that group routes a choice to
     * {@code selectCharactersFromBreakZone}, and a Damage Zone card is not a Character to be
     * chosen off a board.
     */
    static final Pattern OPENING_CHOICE_FROM_DAMAGE_ZONE = Pattern.compile(
        "(?i)^Choose\\s+(?!up\\s+to\\b)\\d+\\s+cards?\\s+in\\s+your\\s+Damage\\s+Zone\\b");

    /**
     * A pronoun or phrase by which a sentence refers back to something already chosen. Used to tell
     * a follow-up clause ("Deal it 4000 damage") from an effect that stands on its own and happens
     * whether or not anything was chosen ("Draw 1 card").
     */
    static final Pattern REFERS_TO_CHOSEN = Pattern.compile(
        "(?i)\\b(?:it|its|them|their|that\\s+\\w+|those|the\\s+former|the\\s+latter)\\b");

    /** The Character kinds a choice can name. "Character" covers all three. */
    static final Pattern CHOSEN_CARD_KIND = Pattern.compile(
        "(?i)\\b(Forwards?|Characters?|Backups?|Monsters?)\\b");

    static final Pattern DIVIDE_OPP_FORWARDS_INTO_GROUPS = Pattern.compile(
        "(?i)^Divide\\s+all\\s+the\\s+Forwards\\s+(?:your\\s+)?opponent\\s+controls?\\s+into\\s+"
        + "(?<groups>\\d+)\\s+groups?(?:\\s*\\([^)]*\\))?[.!]?\\s+"
        + "Your\\s+opponent\\s+selects\\s+1\\s+group\\s+among\\s+them[.!]?\\s+"
        + "Put\\s+all\\s+the\\s+Forwards\\s+of\\s+the\\s+other\\s+groups\\s+into\\s+"
        + "the\\s+Break\\s+Zone[.!]?$");
    /**
     * Matches "Choose 1 Forward [control?] with a power inferior to [CardName]'s [power]. [followup]"
     * Groups: {@code control} — optional "opponent controls" / "you control";
     *         {@code sourcename} — name of the card whose power sets the ceiling;
     *         {@code followup} — effect sentence(s) to apply to the chosen targets.
     */
    static final Pattern CHOOSE_FWD_POWER_INFERIOR_TO_SOURCE = Pattern.compile(
        "(?i)Choose\\s+1\\s+Forward\\s+" +
        "(?:(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control)\\s+)?" +
        "with\\s+a\\s+power\\s+inferior\\s+to\\s+(?<sourcename>.+?)'s(?:\\s+power)?[.,]?\\s+(?<followup>.+)"
    );
    /**
     * Matches "Dull all [the] Forwards with a power [equal or inferior / inferior or equal /
     * equal to or less than] to [CardName]'s [your] opponent controls."
     * Groups: {@code sourcename} — name of the card whose power is the ceiling.
     */
    static final Pattern DULL_ALL_OPP_FWDS_POWER_LE_SOURCE = Pattern.compile(
        "(?i)Dull\\s+all\\s+(?:the\\s+)?Forwards?\\s+with\\s+a\\s+power\\s+" +
        "(?:equal\\s+or\\s+inferior\\s+to|inferior\\s+or\\s+equal\\s+to|equal\\s+to\\s+or\\s+less\\s+than)\\s+" +
        "(?<sourcename>.+?)'s\\s+(?:(?:your\\s+)?opponent\\s+controls?)[.!]?"
    );
    /**
     * Matches "Choose 1 Forward in your Break Zone with a cost inferior to that of the removed
     * Forward. Play it onto the field." — the follow-up half of a Hojo-style remove-then-play chain.
     */
    static final Pattern CHOOSE_FWD_BZ_COST_INFERIOR_TO_REMOVED_PLAY = Pattern.compile(
        "(?i)Choose\\s+1\\s+Forward\\s+in\\s+your\\s+Break\\s+Zone\\s+with\\s+a\\s+cost\\s+" +
        "inferior\\s+to\\s+that\\s+of\\s+the\\s+removed\\s+Forward[.,]?\\s+" +
        "Play\\s+it\\s+onto\\s+(?:the\\s+)?field[.!]?"
    );
    /**
     * Matches "Choose 1 Forward. During this turn, if it is dealt damage, double the damage instead."
     *
     * <p>Unreachable against the current corpus, exactly as its outgoing twin
     * {@link #CHOOSE_FORWARD_DOUBLE_NEXT_OUTGOING} is: {@code tryParseChooseCharacter} is called
     * ahead of this parser in {@code parse()} and claims every text this could match, so 13-059H
     * Scarmiglione — the corpus's only printing — is served by
     * {@link #FOLLOWUP_DOUBLE_INCOMING_DAMAGE_THIS_TURN} in the choose chain instead. He reported
     * "ChooseCharacter / ?" until that followup existed: the machinery here was built for him and
     * never reached. Kept rather than deleted for the reason the twin is, that the golden file can
     * only show that nothing reaches it today.
     */
    static final Pattern CHOOSE_FORWARD_DOUBLE_INCOMING_THIS_TURN = Pattern.compile(
        "(?i)Choose\\s+1\\s+Forward[.,]?\\s+During\\s+this\\s+turn,\\s+if\\s+it\\s+is\\s+dealt\\s+damage,\\s+double\\s+the\\s+damage\\s+instead[.!]?"
    );
    /**
     * Matches "Choose 1 [Job X] Forward. During this turn, the next damage it deals to a Forward
     * becomes double the damage instead. [You can only use this ability once per turn.]"
     * <ul>
     *   <li>Group {@code job} — optional job filter (e.g. {@code "Headhunter"})</li>
     * </ul>
     */
    /**
     * Unreachable against the current corpus: tryParseChooseCharacter is called ahead of this
     * parser in {@code parse()} and claims every text this could match, so the wording is served by
     * {@link #FOLLOWUP_DOUBLE_NEXT_OUTGOING} in the choose chain instead. Kept rather than deleted
     * because the golden file can only show that nothing reaches it today.
     */
    static final Pattern CHOOSE_FORWARD_DOUBLE_NEXT_OUTGOING = Pattern.compile(
        "(?i)Choose\\s+1\\s+(?:Job\\s+(?<job>.+?)\\s+)?Forward[.,]?\\s+" +
        "During\\s+this\\s+turn,\\s+the\\s+next\\s+damage\\s+it\\s+deals\\s+to\\s+a\\s+Forward\\s+" +
        "becomes\\s+double\\s+the\\s+damage\\s+instead[.!]?" +
        "(?:\\s+You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+once\\s+per\\s+turn\\.?)?"
    );
    /**
     * Matches "During this turn, if your ability deals damage to a Forward, double the damage instead."
     */
    static final Pattern DOUBLE_PLAYER_ABILITY_OUTGOING_THIS_TURN = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+if\\s+your\\s+ability\\s+deals?\\s+damage\\s+to\\s+a\\s+Forward,\\s+double\\s+the\\s+damage\\s+instead[.!]?"
    );

    // =========================================================================================
    // Power-boost followups and Counters on a target
    // =========================================================================================
    /**
     * Matches "&lt;subject&gt; gains +N power [and traits]." with no duration clause — a permanent
     * passive field-ability self-boost (e.g. "Gilgamesh gains +1000 power.",
     * "Cid Raines gains +1000 power and First Strike.").
     * <ul>
     *   <li>Group {@code subject} — card name before "gains"</li>
     *   <li>Group {@code amount}  — numeric power amount</li>
     *   <li>Group {@code traits}  — optional traits string (e.g. "and First Strike")</li>
     * </ul>
     */
    static final Pattern FIELD_SELF_POWER_BOOST = Pattern.compile(
        "(?i)(?<subject>.+?)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+[Pp]ower" +
        "(?<traits>(?:\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "[.!]?\\s*$"
    );
    /**
     * Matches "it/they gains/gain +N power [, Haste[, First Strike[, and Brave]]] until end of turn".
     * <ul>
     *   <li>Group 1 — numeric power amount</li>
     *   <li>Group 2 — optional traits string, e.g. {@code ", Haste, and First Strike"}</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_POWER_BOOST = Pattern.compile(
        "(?i)(?:it|they)\\s+gains?\\s+\\+(\\d+)\\s+[Pp]ower" +
        "((?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:(?:the|your)\\s+)?turn"
    );
    /**
     * Matches either word order of the "gains +N power for each [Element | Category X] [Type] you
     * control" followup:
     * <ul>
     *   <li>"Until end of turn, it gains +N power for each [Element] Type you control."</li>
     *   <li>"It gains +N power for each Category VI Character you control until end of turn." —
     *       19-089H Gau</li>
     * </ul>
     * Groups: {@code amount} = per-unit amount, {@code element} = optional element,
     * {@code category} = optional category, {@code chartype} = card type. Groups are doubled
     * because a named group may not repeat across alternatives: the {@code 2}-suffixed set belongs
     * to the trailing-duration order.
     *
     * <p>Kept in step with {@link #SELF_POWER_BOOST_FOR_EACH_CONTROLLED}, the self-targeted twin.
     */
    static final Pattern FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH = Pattern.compile(
        "(?i)(?:" +
            "Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
            "(?:it|they)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+" +
            "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
            "(?:Category\\s+(?<category>\\S+)\\s+)?" +
            "(?<chartype>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control" +
        "|" +
            "(?:it|they)\\s+gains?\\s+\\+(?<amount2>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+" +
            "(?:(?<element2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
            "(?:Category\\s+(?<category2>\\S+)\\s+)?" +
            "(?<chartype2>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control" +
            "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn" +
        ")[.!]?"
    );
    /**
     * Matches "Until the end of the turn, it gains +N power for each [Name] Counter placed on [card]."
     * Groups: {@code perunit} = per-counter power boost; {@code counterName} = counter type name.
     * Uses {@code xValue} captured before any BZ-cost payment cleared the counters.
     * Must be checked before {@link #FOLLOWUP_POWER_BOOST_UNTIL}, which would match only the +N.
     */
    static final Pattern FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH_COUNTER = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?:it|they)\\s+gains?\\s+\\+(?<perunit>\\d+)\\s+[Pp]ower\\s+" +
        "for\\s+each\\s+(?<counterName>.+?)\\s+Counters?\\s+placed\\s+on\\s+.+?[.!]?$",
        Pattern.DOTALL
    );
    /**
     * Matches "Place N [Name] Counter(s) on it[/them]."
     * Groups: {@code count} — number of counters; {@code name} — counter type name.
     */
    static final Pattern FOLLOWUP_PLACE_COUNTER_ON_IT = Pattern.compile(
        "(?i)Place\\s+(?<count>\\d+)\\s+(?<name>.+?)\\s+Counters?\\s+on\\s+(?:it|them)[.!]?"
    );
    /**
     * The Choose chain's reading of {@link #FOLLOWUP_PLACE_COUNTER_ON_IT}, anchored for
     * {@code matches()}: "Place N [Name] Counter(s) on it/them[ and [Self]]." — Gargas 17-045R,
     * Kimahri 16-108C, Orphan 11-025H; the {@code also} group is Tidus 27-102R's "on it and Tidus",
     * which the caller accepts only when it names the source.
     */
    static final Pattern CHOSEN_PLACE_COUNTERS = Pattern.compile(
        "(?i)Place\\s+(?<count>\\d+)\\s+(?<name>[A-Za-z][A-Za-z' -]*?)\\s+Counters?\\s+on\\s+(?:it|them)" +
        "(?:\\s+and\\s+(?<also>[^.!]+?))?\\s*[.!]?"
    );
    /** "Return the first Forward to its owner's hand, dull and Freeze the other." (13-127H Chime), "Remove the first Forward from the game, and break the other." (4-114L Raiden). */
    static final Pattern CHOSEN_FIRST_LEAVES = Pattern.compile("(?i)\\b(?:Return|Remove)\\s+the\\s+first\\s+Forward\\b[^.]*\\bthe\\s+other\\b");
    /** A "choose …" whose followup sets the pick's power: "its power becomes 4000" (17-060C Yagudo, 1-216S Wakka); {@code n}. */
    static final Pattern CHOSEN_POWER_BECOMES = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+[^.\"]*\\bits\\s+power\\s+becomes\\s+(?<n>\\d+)\\b");
    /** 27-102R Tidus's "Place 1 Guardian Counter on it and Tidus." inside the whole "choose …" text; {@code also} is the other card. */
    static final Pattern CHOSEN_AND_ANOTHER_GET_COUNTERS = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+Place\\s+\\d+\\s+[^.]+?\\s+Counters?\\s+on\\s+it\\s+and\\s+(?<also>[^.]+)\\.");
    /** 30-046C Firion's "Activate it and Firion." inside the whole "choose …" text; {@code also} is the other card. */
    static final Pattern CHOSEN_AND_ANOTHER_ACTIVATE = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+Activate\\s+it\\s+and\\s+(?<also>[^.]+)\\.");
    /**
     * Matches "Select 1 Counter placed on it, and remove the selected Counter."
     * The counter type is chosen by the player at resolution time (dialog if multiple types).
     */
    static final Pattern FOLLOWUP_REMOVE_ONE_COUNTER = Pattern.compile(
        "(?i)Select\\s+1\\s+Counter\\s+placed\\s+on\\s+(?:it|them)[,.]?\\s+" +
        "and\\s+remove\\s+the\\s+selected\\s+Counter[.!]?"
    );
    /**
     * Matches "Deal it N damage for each [Name] Counter(s) placed on [card]."
     * Groups: {@code perunit} = damage per counter; {@code counterName} = counter type name.
     * Uses {@code xValue} captured before any BZ-cost payment cleared the counters.
     * Must be checked before {@link #FOLLOWUP_DAMAGE_FOR_EACH}, which would match only the flat N damage.
     */
    static final Pattern FOLLOWUP_DAMAGE_FOR_EACH_COUNTER = Pattern.compile(
        "(?i)Deal\\s+it\\s+(?<perunit>\\d+)\\s+damage\\s+" +
        "for\\s+each\\s+(?<counterName>.+?)\\s+Counters?\\s+placed\\s+on\\s+.+?[.!]?$",
        Pattern.DOTALL
    );
    /**
     * Matches "Deal it N damage for each card you discarded to cast [Self]." — 26-073C Dyne, the
     * only printing. Group {@code perunit} is the damage per discarded card.
     *
     * <p>Must be checked before {@link #FOLLOWUP_DAMAGE_FOR_EACH}, whose {@code base} group would
     * match the flat N and drop the multiplier, which is what left Dyne dealing a flat 4000
     * however many cards had been pitched for it.
     */
    static final Pattern FOLLOWUP_DAMAGE_FOR_EACH_DISCARDED_TO_CAST = Pattern.compile(
        "(?i)Deal\\s+(?:it|them)\\s+(?<perunit>\\d+)\\s+damage\\s+" +
        "for\\s+each\\s+card\\s+you\\s+discarded\\s+to\\s+(?:cast|play)\\s+.+?[.!]?$",
        Pattern.DOTALL
    );
    /** "For each Job Moogle you control, it gains +1000 power until the end of the turn." (2-086C Sorbet): the count first. */
    static final Pattern COUNT_FIRST_POWER_BOOST = Pattern.compile(
        "(?i)^For\\s+each\\s+(?<count>[^,.]+?\\s+you\\s+control),\\s+" +
        "(?<gain>(?:it|they)\\s+gains?\\s+\\+\\d+\\s+power)(?=\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)"
    );
    /**
     * Matches "it gains +N power for each [Job (name)] / Job name [Type] you control until end of turn"
     * in both word orders (until-prefix or until-suffix).
     * Groups: {@code amount}/{@code amount2} = per-unit amount; {@code jobb}/{@code jobb2} = bracket job name;
     * {@code jobw}/{@code jobw2} = written job name; {@code jobt}/{@code jobt2} = optional type qualifier.
     * Must be checked before {@link #FOLLOWUP_POWER_BOOST_UNTIL}, which would match the +N and drop the rest.
     */
    static final Pattern FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH_JOB = Pattern.compile(
        "(?i)(?:" +
            "Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
            "(?:it|they)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+" +
            "(?:\\[Job\\s+\\((?<jobb>[^)]+)\\)\\]|Job\\s+(?<jobw>.+?)(?:\\s+(?<jobt>Forwards?|Backups?|Monsters?))?)" +
            "\\s+you\\s+control" +
        "|" +
            "(?:it|they)\\s+gains?\\s+\\+(?<amount2>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+" +
            "(?:\\[Job\\s+\\((?<jobb2>[^)]+)\\)\\]|Job\\s+(?<jobw2>.+?)(?:\\s+(?<jobt2>Forwards?|Backups?|Monsters?))?)" +
            "\\s+you\\s+control" +
            "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn" +
        ")[.!]?"
    );
    /**
     * Matches either word order of the "gains +N power for each point of damage you have received"
     * followup:
     * <ul>
     *   <li>"Until the end of the turn, it gains [Keywords and] +N power for each point of damage
     *       you have received." — 16-064C Dark Knight, 10-075C Warrior</li>
     *   <li>"It gains +N power for each point of damage you have received until the end of the
     *       turn." — 4-074C Dark Knight, the same character printed the other way round</li>
     * </ul>
     * <ul>
     *   <li>Group {@code traits}  — keywords granted alongside the boost; empty when none</li>
     *   <li>Group {@code perunit} / {@code perunit2} — per-damage power amount; the
     *       {@code 2}-suffixed group belongs to the trailing-duration order, because a named group
     *       may not repeat across alternatives</li>
     * </ul>
     * Must be checked before {@link #FOLLOWUP_POWER_BOOST_UNTIL}, which would match the +N and drop the rest.
     *
     * <p>The keywords are read here rather than left to {@link #FOLLOWUP_KEYWORD_GRANT_UNTIL},
     * which is checked later in the same chain: that one scans with {@code find()} and needs
     * nothing after the keyword, so a text pairing the two had its whole power clause claimed and
     * dropped — 23-058C Dark Knight granted Brave and no power at all, and 10-075C Warrior the
     * same. Warrior repeats the verb ("it gains Brave and it gains +1000 power …"), which is why
     * the separator admits an optional second "it gains".
     *
     * <p>The trailing arm takes no keywords, because no printing pairs them with that word order.
     * One that did would fail to match and read as an unhandled followup, which is the right
     * failure: {@link #FOLLOWUP_POWER_BOOST} cannot claim either arm — it needs "until" directly
     * after the power clause, and here "for each …" sits between them — so nothing silently takes
     * the boost and drops the scaling.
     *
     * <p>Kept in step with {@link #FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH}, which models both orders
     * of the you-control sibling the same way.
     */
    static final Pattern FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH_SELF_DMG = Pattern.compile(
        "(?i)(?:" +
            "Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
            "(?:it|they)\\s+gains?\\s+" +
            "(?<traits>(?:(?:Haste|First\\s+Strike|Brave)(?:\\s*,\\s*|\\s+and\\s+)(?:(?:it|they)\\s+gains?\\s+)?)*)" +
            "\\+(?<perunit>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+point\\s+of\\s+damage\\s+you\\s+have\\s+received" +
        "|" +
            "(?:it|they)\\s+gains?\\s+\\+(?<perunit2>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+point\\s+of\\s+" +
            "damage\\s+you\\s+have\\s+received\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:(?:the|your)\\s+)?turn" +
        ")[.!]?"
    );
    static final Pattern FOLLOWUP_POWER_BOOST_UNTIL = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:(?:the|your)\\s+)?turn\\s*,\\s+" +
        "(?:it|they)\\s+gains?\\s+\\+(\\d+)\\s+[Pp]ower" +
        "((?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)"
    );
    /**
     * "It/they gains [TraitA] or [TraitB] until [the] end of [the] turn." — player picks one trait.
     * Groups {@code t1} and {@code t2} are the two trait names.  Must be checked before
     * {@link #FOLLOWUP_KEYWORD_GRANT} since the latter doesn't handle the "or" separator.
     */
    static final Pattern FOLLOWUP_KEYWORD_GRANT_CHOICE = Pattern.compile(
        "(?i)(?:it|they)\\s+gains?\\s+" +
        "(?<t1>Haste|First\\s+Strike|Brave)\\s+or\\s+(?<t2>Haste|First\\s+Strike|Brave)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn"
    );
    /**
     * Matches "it/they gains Haste/First Strike/Brave [and …] until end of turn" with no power amount.
     * <ul>
     *   <li>Group 1 — traits string, e.g. {@code "Haste"} or {@code "Haste and First Strike"}</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_KEYWORD_GRANT = Pattern.compile(
        "(?i)(?:it|they)\\s+gains?\\s+" +
        "((?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))+)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn"
    );
    /**
     * Alternate word order: "Until the end of the turn, it/they gains Haste/First Strike/Brave [and …]"
     * with no power amount (EOT prefix, keywords only).
     * <ul>
     *   <li>Group 1 — traits string, e.g. {@code "Haste and First Strike"}</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_KEYWORD_GRANT_UNTIL = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?:it|they)\\s+gains?\\s+" +
        "((?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))+)" +
        "[.!]?"
    );
    /**
     * "Until the end of the turn, it gains Brave and "This Forward can attack twice in the same
     * turn."" — 15-056R Filo, 11-049R Chelinka. Anchored, and ahead of
     * {@link #FOLLOWUP_KEYWORD_GRANT_UNTIL}, which is its prefix. Group {@code traits}.
     */
    static final Pattern FOLLOWUP_KEYWORDS_AND_ATTACK_TWICE_UNTIL = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+it\\s+gains\\s+" +
        "(?<traits>(?:Haste|First\\s+Strike|Brave)(?:\\s*,\\s*(?:Haste|First\\s+Strike|Brave))*)\\s*,?\\s+and\\s+" +
        "[\"']This\\s+Forward\\s+can\\s+attack\\s+twice\\s+in\\s+the\\s+same\\s+turn\\.?[\"'][.!]?$"
    );

    // =========================================================================================
    // Standalone power and trait grants
    // =========================================================================================
    /**
     * Matches "Until [the] end of [the] turn, &lt;subject&gt; gains +N power and
     * '<em>When &lt;subject&gt; attacks, &lt;attackEffect&gt;</em>'."
     * Used by action abilities that temporarily grant a power boost AND an attack auto-ability
     * (e.g. Black Mage's 《C》 ability).
     * <ul>
     *   <li>Group {@code subject}      — card name, must match {@code source.name()}</li>
     *   <li>Group {@code amount}       — power boost value</li>
     *   <li>Group {@code attackEffect} — the effect text that fires when the card attacks</li>
     * </ul>
     */
    static final Pattern STANDALONE_POWER_BOOST_AND_ATTACK_TRIGGER = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?<subject>.+?)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+[Pp]ower\\s+and\\s+" +
        "\"(?<clause>When\\s+[^\"]+?\\s+attacks?\\s*,\\s+(?<attackEffect>[^\"]+?))\"\\s*[.!]?\\s*$",
        Pattern.DOTALL
    );
    /**
     * Matches "Until the end of the turn, [Name] gains +N power and [Name]/it cannot be
     * chosen by your opponent's Summons/abilities." (Quina) — a self-buff granting a power
     * boost AND opponent-targeting protection simultaneously.
     * <ul>
     *   <li>Group {@code subject}  — card name before "gains"; must match {@code source.name()}</li>
     *   <li>Group {@code amount}   — power boost value</li>
     *   <li>Group {@code subject2} — card name (or "it") before "cannot be chosen"</li>
     *   <li>Group {@code scope}    — "Summons", "abilities", or "Summons or abilities"</li>
     * </ul>
     */
    static final Pattern STANDALONE_POWER_BOOST_AND_CANNOT_BE_CHOSEN = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?<subject>.+?)\\s+gains?\\s+\\+(?<amount>\\d+)\\s+[Pp]ower\\s+and\\s+" +
        "(?<subject2>.+?)\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+" +
        "(?<scope>Summons?(?:\\s+or\\s+abilities)?|abilities)\\s*\\.?"
    );
    /**
     * Matches "Until the end of the turn, [name] gains [traits] and '[name] cannot be blocked.'"
     * Used when a self-buff grants keyword traits AND unblockable status simultaneously.
     * Groups: {@code subject} — card name; {@code traits} — keyword list.
     */
    static final Pattern STANDALONE_GAINS_TRAITS_AND_CANNOT_BE_BLOCKED = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?<subject>.+?)\\s+gains?\\s+" +
        "(?<traits>(?:Haste|First\\s+Strike|Brave)(?:\\s+and\\s+(?:Haste|First\\s+Strike|Brave))*)" +
        "\\s+and\\s+\".+?\\s+cannot\\s+be\\s+blocked\\.?\"[.!]?"
    );
    /**
     * Matches "[name] gains [traits] and '[name] cannot be blocked.' until the end of the turn."
     * — trailing-order sibling of {@link #STANDALONE_GAINS_TRAITS_AND_CANNOT_BE_BLOCKED} (e.g.
     * Queen's Speedrush: {@code Queen gains Haste and "Queen cannot be blocked" until the end of
     * the turn.}). Groups: {@code subject} — card name; {@code traits} — keyword list.
     */
    static final Pattern STANDALONE_GAINS_TRAITS_AND_CANNOT_BE_BLOCKED_TRAILING = Pattern.compile(
        "(?i)(?<subject>.+?)\\s+gains?\\s+" +
        "(?<traits>(?:Haste|First\\s+Strike|Brave)(?:\\s+and\\s+(?:Haste|First\\s+Strike|Brave))*)" +
        "\\s+and\\s+\".+?\\s+cannot\\s+be\\s+blocked\\.?\"" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /** Matches "Choose 1 card removed from the game. Remove 1 Warp Counter from it." */
    static final Pattern CHOOSE_WARP_CARD_REMOVE_COUNTER = Pattern.compile(
        "(?i)^Choose\\s+1\\s+card\\s+removed\\s+from\\s+the\\s+game\\.\\s*" +
        "Remove\\s+1\\s+Warp\\s+Counter\\s+from\\s+it[.!]?"
    );
    /**
     * Matches "Choose 1 card removed from the game with a Warp Counter on it. You may remove 1
     * Warp Counter from it." (Vayne) — the optional-removal variant: choosing the target is
     * mandatory, but the removal itself is a "you may" decision.
     */
    static final Pattern CHOOSE_WARP_CARD_MAY_REMOVE_COUNTER = Pattern.compile(
        "(?i)^Choose\\s+1\\s+card\\s+removed\\s+from\\s+the\\s+game\\s+with\\s+a\\s+Warp\\s+Counter\\s+on\\s+it\\.\\s*" +
        "You\\s+may\\s+remove\\s+1\\s+Warp\\s+Counter\\s+from\\s+it[.!]?"
    );
    /** Matches "[Name] gains '[Name] cannot be blocked.' until the end of the turn." */
    static final Pattern STANDALONE_GAINS_CANNOT_BE_BLOCKED = Pattern.compile(
        "(?i)(?<subject>.+?)\\s+gains?\\s+\".+?\\s+cannot\\s+be\\s+blocked\\.?\"" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches standalone "Until the end of the turn, &lt;subject&gt; gains +N power [and traits]".
     * Used when the subject is a specific card name rather than "it"/"they".
     * <ul>
     *   <li>Group {@code subject} — card name or pronoun before "gains"</li>
     *   <li>Group {@code amount}  — numeric power amount</li>
     *   <li>Group {@code traits}  — optional traits string</li>
     * </ul>
     */
    static final Pattern STANDALONE_POWER_BOOST_UNTIL = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?<subject>.+?)\\s+gains?\\s+" +
        "(?:\\+(?<amount>\\d+)\\s+[Pp]ower)?" +
        "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "[.\\s]*$"
    );
    /**
     * Matches "Until the end of the turn, &lt;subject&gt;['s power becomes N | gains traits and
     * &lt;subject&gt;'s power becomes N]" — e.g. Bartz 7-059L's Dual-Wield:
     * "Until the end of the turn, Bartz gains First Strike and Bartz's power becomes 10000."
     *
     * <p>Unlike the "its power becomes N" wording handled by {@link #FOLLOWUP_POWER_BECOMES},
     * this form replaces the card's <em>base</em> power, so boosts and reductions from other
     * effects still apply on top of the new value.
     * <ul>
     *   <li>Group {@code subject} — the card named before "gains" (absent when there is no trait clause)</li>
     *   <li>Group {@code traits}  — the granted keywords (absent when there is no trait clause)</li>
     *   <li>Group {@code powersubject} — the card whose power is set</li>
     *   <li>Group {@code power}   — the new base power</li>
     * </ul>
     */
    static final Pattern STANDALONE_SELF_BASE_POWER_BECOMES_UNTIL = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?:(?<subject>.+?)\\s+gains?\\s+" +
        "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))+)\\s+and\\s+)?" +
        "(?<powersubject>.+?)'s\\s+power\\s+becomes\\s+(?<power>\\d+)[.!]?\\s*$"
    );
    /**
     * Matches "Double the power of &lt;subject&gt; until [the] end of [the] turn".
     * <ul>
     *   <li>Group {@code subject} — card name before "until"</li>
     * </ul>
     */
    static final Pattern STANDALONE_DOUBLE_POWER_UNTIL = Pattern.compile(
        "(?i)Double\\s+the\\s+power\\s+of\\s+(?<subject>.+?)\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "Until the end of the turn, &lt;subject&gt; doubles its power [and gains traits]".
     * <ul>
     *   <li>Group {@code subject} — card name before "doubles"</li>
     *   <li>Group {@code traits}  — optional trailing text (e.g. "and gains First Strike and Brave")</li>
     * </ul>
     */
    /**
     * Matches "[Self] can attack twice|N times this turn." standing as a sentence of its own —
     * 1-128R Gilgamesh's Morphing Time.
     *
     * <p>The only turn-scoped multi-attack grant in the corpus that is neither printed as a field
     * ability ({@code CardData.FIELD_CAN_ATTACK_TWICE}) nor quoted inside one
     * ({@link #GRANTED_CAN_ATTACK_TWICE}), and the only one spelled "this turn" rather than "in the
     * same turn". It is read from the doubling parser rather than from a dispatch of its own,
     * because that parser already claims the sentence in front of it and no card prints this one
     * alone; the constant is here so a card that ever does has something to reach for.
     *
     * <p>Anchored at both ends. It is tried against whatever follows the clause the doubling
     * pattern matched, and that tail is not always a sentence — see the note on the parser.
     */
    static final Pattern SELF_CAN_ATTACK_N_TIMES_THIS_TURN = Pattern.compile(
        "(?i)^(?<subj>[A-Z][A-Za-z''\\-\\s()]+?)\\s+can\\s+attack\\s+" +
        "(?:twice|(?<count>\\d+)\\s+times)\\s+this\\s+turn[.!]?$"
    );
    static final Pattern STANDALONE_DOUBLES_ITS_POWER_UNTIL = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?<subject>.+?)\\s+doubles?\\s+its\\s+power(?<traits>[^.!]*)"
    );
    /**
     * Matches "At the beginning of your next turn's Main Phase 1 and until the end of the same
     * turn, &lt;subject&gt;'s power will double."
     * <ul>
     *   <li>Group {@code subject} — card name before "'s power will double"</li>
     * </ul>
     */
    static final Pattern STANDALONE_DOUBLE_POWER_MAIN_PHASE_NEXT_TURN = Pattern.compile(
        "(?i)At\\s+the\\s+beginning\\s+of\\s+your\\s+next\\s+turn's\\s+Main\\s+Phase\\s+1" +
        "\\s+and\\s+until\\s+the\\s+end\\s+of\\s+the\\s+same\\s+turn\\s*,\\s+" +
        "(?<subject>.+?)'s\\s+power\\s+will\\s+double[.!]?"
    );

    // =========================================================================================
    // Power reduction
    // =========================================================================================
    /**
     * Matches "it/they loses/lose [N power] [, traits] until end of turn".
     * Both power and traits are optional, but at least one must be present in practice.
     * <ul>
     *   <li>Group 1 — optional numeric power amount (absent = traits-only)</li>
     *   <li>Group 2 — optional traits string</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_POWER_REDUCE = Pattern.compile(
        "(?i)(?:it|they)\\s+loses?\\s+" +
        "(?:(\\d+)\\s+[Pp]ower)?" +
        "((?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn"
    );
    /** Matches "Its/Their power becomes N until the end of the turn." — group 1 is the target power. */
    /**
     * Matches "If N or more [X] Counters are placed on [CardName], its power also becomes P until
     * the end of the turn." — Porom 15-119L's second sentence.
     *
     * <p>A rider on the Forward the first sentence already chose, so it is built where
     * {@code lastChosenTargets()} can reach it rather than parsed as a standalone effect: "its"
     * names that Forward, while the counters counted are the ability source's own.
     *
     * <p>Groups: {@code count} — counters required; {@code countername} — which kind;
     * {@code name} — the card they sit on; {@code power} — the power the chosen Forward drops to.
     */
    static final Pattern SECONDARY_IF_SOURCE_COUNTERS_POWER_BECOMES = Pattern.compile(
        "(?i)^If\\s+(?<count>\\d+)\\s+or\\s+more\\s+(?<countername>\\S+)\\s+Counters?\\s+are\\s+placed\\s+on\\s+" +
        "(?<name>[^,]+),\\s+its\\s+power\\s+also\\s+becomes\\s+(?<power>\\d+)\\s+until\\s+" +
        "(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$"
    );
    /**
     * "If <condition>, <action> it/them/this Forward also." — the second sentence of a choose
     * followup, adding one more action to the cards the first sentence already picked, but only
     * when a condition holds. Three printings: 1-059R Laguna ("If you control Card Name Squall,
     * Freeze this forward also"), 1-043H Snow ("If you have cast Card Name Shiva this turn,
     * Freeze it also") and 5-029L Orphan ("If you control 5 or more Ice Characters, Freeze them
     * also").
     *
     * <p>Anchored end to end, and read <b>ahead of</b> the plain break/dull/freeze secondaries,
     * which all scan with {@code find()}: each of them matched its verb inside this sentence and
     * applied it unconditionally. That is not what went wrong for these three — the primary
     * sentence claimed the followup first and this one was dropped whole — but it is what would
     * go wrong the moment the split handed it over.
     *
     * <p>{@code action} is left open rather than listed, and validated by handing
     * "{@code <action> it}" to {@code parseTargetAction}: the vocabulary of things a followup can
     * do to an already-chosen card lives there, and duplicating it here would date.
     *
     * <p>Groups: {@code cond} — the gate, in the wording {@code parseControlCondition} or the
     * cast-this-turn form reads; {@code action} — the verb phrase.
     */
    static final Pattern SECONDARY_CONDITION_GATED_ACTION_ALSO = Pattern.compile(
        "(?i)^If\\s+(?<cond>.+?),\\s+(?<action>.+?)\\s+" +
        "(?:it|them|this\\s+(?:Forward|Character|Backup|Monster))\\s+also[.!]?$"
    );

    /**
     * "If &lt;condition&gt;, &lt;alt&gt; instead." as the one sentence after a choose followup's
     * base — 17-069C Warrior's "If you have received a point of damage this turn, it gains +10000
     * power until the end of the turn instead." Read by {@code stateGatedInsteadUpgrade}, which
     * validates both groups by parsing them; no period inside either, so a second sentence after
     * the upgrade declines rather than being read into it — except inside a quotation, which ends
     * its own sentence: 13-045R Dryad's alt grants "This Character cannot be chosen … abilities."
     */
    static final Pattern SECONDARY_STATE_GATED_INSTEAD = Pattern.compile(
        "(?i)^If\\s+(?<cond>[^.,]+?),\\s+(?<alt>(?:[^.\"]|\"[^\"]*\")+?)\\s+instead[.!]?$"
    );

    /**
     * "At the end of the turn, &lt;return it to its owner's hand | remove it from the game | break
     * it&gt;." as the sentence after a choose followup — 9-110C King of Concordia, 1-104H. The
     * {@code action} group names which.
     */
    static final Pattern SECONDARY_AT_END_OF_TURN_ACTION = Pattern.compile(
        "(?i)^At\\s+the\\s+end\\s+of\\s+(?:the|this)\\s+turn,\\s+(?<action>"
            + "return\\s+(?:it|them)\\s+to\\s+(?:its|their)\\s+owners?'?s?\\s+hands?"
            + "|remove\\s+(?:it|them)\\s+from\\s+the\\s+game"
            + "|break\\s+(?:it|them))[.!]?$"
    );

    /**
     * "Play it/them onto the field at the end of the turn." after a remove-from-game followup —
     * 15-047R Kytes, 20-046C Ghost (VII), 26-049R Cactuar Conductor.
     */
    static final Pattern SECONDARY_PLAY_REMOVED_AT_END_OF_TURN = Pattern.compile(
        "(?i)^Play\\s+(?:it|them)\\s+onto\\s+the\\s+field\\s+at\\s+the\\s+end\\s+of\\s+(?:the|this)\\s+turn[.!]?$"
    );

    /** "If &lt;cond&gt;, also &lt;action&gt;." — {@code secondaryConditionGatedAlsoAction}. */
    static final Pattern SECONDARY_IF_ALSO_ACTION = Pattern.compile(
        "(?i)^If\\s+(?<cond>[^.,]+?),\\s+also\\s+(?<action>[^.]+?)[.!]?$"
    );

    /** "the discarded card is &lt;filter&gt;" — a condition on the card the effect discarded. */
    static final Pattern DISCARDED_CARD_IS = Pattern.compile(
        "(?i)^the\\s+discarded\\s+card\\s+is\\s+(?<filter>.+)$"
    );

    /**
     * One "If its cost is N or less|more, &lt;action&gt;." sentence of a choose followup — 29-037C
     * MAI prints two, one per branch. "If its cost is X, …" (8-078L Nacht) is exact, with X what the
     * activation paid; groups {@code n} and {@code cmp} are then unset. Read by {@code costGatedBranches}.
     */
    static final Pattern CHOSEN_COST_GATED_SENTENCE = Pattern.compile(
        "(?i)^If\\s+its\\s+cost\\s+is\\s+(?:(?<n>\\d+)\\s+or\\s+(?<cmp>less|more)|X),\\s+(?<action>[^.]+?)[.!]?$"
    );

    /** "If its cost is X" — a payoff that reaches only a chosen card costing exactly the X paid. */
    static final Pattern CHOSEN_COST_IS_X = Pattern.compile("(?i)\\bif\\s+its\\s+cost\\s+is\\s+X\\b");

    /**
     * "During this turn, " in front of "if you …" — a question about the player, answered now (15-122L
     * Mog (VI)). Not in front of "if it is dealt damage …": that is a replacement standing for the
     * rest of the turn (13-059H Scarmiglione, 5-136C), and the lead-in is what makes it one.
     */
    static final Pattern LEADING_DURING_THIS_TURN_IF = Pattern.compile(
        "(?i)^During\\s+this\\s+turn,\\s+(?=if\\s+you\\b)"
    );

    /** "Break Zone" anywhere in a choose header: the choice is made from a Break Zone. */
    static final Pattern BREAK_ZONE_WORDS = Pattern.compile("(?i)\\bBreak\\s+Zone\\b");

    /** "it is &lt;what&gt;" — an upgrade condition about the chosen card (1-106C Golem, 16-055C). */
    static final Pattern CHOSEN_CARD_IS = Pattern.compile("(?i)^it\\s+is\\s+(?<what>.+)$");

    /** "Deal it N damage for each CP required to cast the discarded card." — 17-098R Cissnei. */
    static final Pattern FOLLOWUP_DAMAGE_PER_CP_OF_DISCARDED = Pattern.compile(
        "(?i)^Deal\\s+(?:it|them)\\s+(?<perunit>\\d+)\\s+damage\\s+for\\s+each\\s+CP\\s+required\\s+to\\s+"
            + "(?:cast|play)\\s+the\\s+discarded\\s+card[.!]?$"
    );

    /** "Deal it N damage for each CP required to cast it." — the chosen card's own cost; 12-059C Kujata. */
    static final Pattern FOLLOWUP_DAMAGE_PER_CP_OF_CHOSEN = Pattern.compile(
        "(?i)^Deal\\s+it\\s+(?<perunit>\\d+)\\s+damage\\s+for\\s+each\\s+CP\\s+required\\s+to\\s+cast\\s+it[.!]?$"
    );

    /** "At the beginning of the next Main Phase 1, put it into the Break Zone." — 17-109R Cú Chulainn. */
    static final Pattern FOLLOWUP_NEXT_MAIN_PHASE_1_PUT_TO_BZ = Pattern.compile(
        "(?i)^At\\s+the\\s+beginning\\s+of\\s+the\\s+next\\s+Main\\s+Phase\\s+1,\\s+"
            + "put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone[.!]?$"
    );

    /** "At the beginning of your next Main Phase 1, if [X] is on your field, break it." — 4-007H Cyan. Group {@code cardName}. */
    static final Pattern FOLLOWUP_YOUR_NEXT_MAIN_PHASE_1_COND_BREAK = Pattern.compile(
        "(?i)^At\\s+the\\s+beginning\\s+of\\s+your\\s+next\\s+Main\\s+Phase\\s+1,\\s+"
            + "if\\s+(?<cardName>[^,]+?)\\s+is\\s+on\\s+your\\s+field,\\s+break\\s+(?:it|them)[.!]?$"
    );

    /** A leading "If &lt;condition&gt;, " — a gate in front of a clause's action. */
    static final Pattern LEADING_IF_GATE = Pattern.compile("(?i)If\\s+[^,]+,\\s+");

    /** The joins {@code targetActionAndEffect} tries between two actions: " and " or ", and ". */
    static final Pattern CLAUSE_AND_JOIN = Pattern.compile("(?i),?\\s+and\\s+");

    /**
     * The chosen card(s) as a subject: "and they gain +1000 power" (21-107R Mihli). Used with
     * {@code lookingAt()} for a clause that opens with it; with {@code find()} it also catches the
     * "they" that {@link #REFERS_TO_CHOSEN} leaves out.
     */
    static final Pattern CHOSEN_AS_SUBJECT = Pattern.compile("(?i)\\b(?:it|they)\\b");

    /**
     * A clause that goes on to a second action: ", and …", ", then …" or "and &lt;verb&gt;". Used to decline a
     * clause before handing it to a reader that matches with {@code find()} and could take the
     * first action alone ({@code stateGatedInsteadUpgrade}).
     */
    static final Pattern JOINS_SECOND_ACTION = Pattern.compile(
        "(?i),\\s+(?:and|then)\\b|\\band\\s+(?:deal|draw|activate|dull|freeze|break|return|put|remove|discard|play|search"
            + "|select|reveal|gain|lose|it|they|you|your|choose)\\b"
    );

    /** A grant payload that is one quotation, with an optional trailing "until the end of the turn". */
    static final Pattern QUOTED_GRANT_PAYLOAD = Pattern.compile(
        "(?is)^\"(?<quoted>[^\"]+)\"(?:\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?$"
    );

    /**
     * "If it is [a] &lt;filter&gt;, [until the end of the turn,] it also gains &lt;payload&gt;." — a
     * choose followup's second sentence, adding a further grant to the card the first sentence
     * chose, gated on <em>what that card is</em>.
     *
     * <p>The sibling of {@link #SECONDARY_CONDITION_GATED_ACTION_ALSO} and easily confused with it,
     * but the gate asks a different question. That one asks about the board — what you control,
     * what you have cast — and so is answered once for the whole selection. This one asks about the
     * chosen card itself, so it is answered per target: choose two, and only the ones matching the
     * filter get the extra.
     *
     * <p>Five printings, and the payload is what the reader has to understand. 6-004C Kiros grants
     * keywords ("Haste, First Strike and Brave"), which the target action vocabulary reads; 15-004C
     * Edgar and 9-075R Yang grant a quoted trigger, and 25-061R Scarmiglione a quoted "cannot be
     * chosen" shield, each read by its own branch. 9-017C Belias gates on damage received rather
     * than on the card. A payload none of them reads is matched here and declined, which is the rule
     * the choose chain's quoted-grant branches already follow: better visibly unhandled than
     * resolved as a no-op.
     *
     * <p>Yang's word order puts the duration first, so the optional prefix is admitted; it costs
     * nothing and the sentence means the same either way.
     *
     * <p>Groups: {@code cond} — the filter, in the wording {@link ActionResolver#parseRevealCondition}
     * reads; {@code payload} — what is gained, validated by handing "it gains &lt;payload&gt;" to
     * {@code parseTargetAction}.
     */
    static final Pattern SECONDARY_CHOSEN_CARD_GATED_GRANT_ALSO = Pattern.compile(
        "(?i)^If\\s+it\\s+is\\s+(?<cond>.+?),\\s+" +
        "(?:until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?" +
        "it\\s+also\\s+gains\\s+(?<payload>.+?)[.!]?$",
        Pattern.DOTALL
    );

    /**
     * "If it is [a] &lt;filter&gt;, [Self] gains &lt;grant&gt;." — a choose secondary gated on what the
     * chosen card is, paying off on the <em>source</em> rather than on the card. 12-075R Alba, the
     * one printing, who prints two of them: "choose 1 card in your opponent's Break Zone. Remove it
     * from the game. If it is a Summon, Alba gains Haste until the end of the turn. If it is a
     * Character, Alba gains +3000 power until the end of the turn."
     *
     * <p>The sibling of {@link #SECONDARY_CHOSEN_CARD_GATED_GRANT_ALSO}, sharing its gate and
     * differing in where the grant lands. {@code subject} is what separates them and is checked
     * against the source's name: every other printing of this sentence shape says "it", meaning the
     * card the primary chose, and belongs to that one — 16-055C Chocobo Sam and 1-106C Golem say
     * "it gains" without the "also", so they reach this pattern and are declined on the subject.
     *
     * <p>Groups: {@code cond} — the filter, in the wording {@link ActionResolver#parseRevealCondition}
     * reads; {@code subject} — who is granted; {@code grant} — the whole payoff sentence, handed to
     * {@code parse} so the self-boost family reads it as it would standing alone.
     */
    static final Pattern SECONDARY_CHOSEN_CARD_GATED_SOURCE_GRANT = Pattern.compile(
        "(?i)^If\\s+it\\s+is\\s+(?<cond>[^,]+),\\s+" +
        "(?<grant>(?<subject>.+?)\\s+gains\\s+.+?)[.!]?$",
        Pattern.DOTALL
    );

    /**
     * The "you have cast Card Name X this turn" wording of
     * {@link #SECONDARY_CONDITION_GATED_ACTION_ALSO}'s condition — 1-043H Snow's gate. Read first
     * because it is not a control condition at all: it asks what was cast, not what is on the
     * field, and handing it to {@code parseControlCondition} would answer for a board state
     * nobody asked about.
     */
    static final Pattern ALSO_GATE_CAST_NAMED_THIS_TURN = Pattern.compile(
        "(?i)^you\\s+have\\s+cast\\s+(?:an?\\s+)?Card\\s+Name\\s+(?<name>.+?)\\s+this\\s+turn$"
    );

    /**
     * The "you control &lt;X&gt;" wording of the same condition, stripped down to the noun phrase
     * {@code CardData.parseControlCondition} reads — 1-059R Laguna's "Card Name Squall" and
     * 5-029L Orphan's "5 or more Ice Characters".
     */
    static final Pattern ALSO_GATE_YOU_CONTROL = Pattern.compile(
        "(?i)^you\\s+control\\s+(?<cond>\\S.*)$"
    );
    /**
     * "If its power has been increased or decreased, break it." — 12-049H Diabolos, the choose
     * followup that breaks only a Forward whose power is not the one printed on it.
     *
     * <p>Anchored end to end, and read ahead of the plain break followup: that one scans with
     * {@code find()} and matched "break it" inside this sentence, dropping the condition and
     * breaking whatever was chosen.
     */
    static final Pattern FOLLOWUP_BREAK_IF_POWER_CHANGED = Pattern.compile(
        "(?i)^If\\s+(?:its|their)\\s+power\\s+has\\s+been\\s+(?:increased\\s+or\\s+decreased" +
        "|decreased\\s+or\\s+increased),\\s+break\\s+(?:it|them)[.!]?$"
    );
    /**
     * "If it is dull or has received damage, break it." — 27-031H Moomba, the choose followup that
     * breaks a chosen Forward only when it is dull or carries damage.
     *
     * <p>Anchored end to end and read ahead of the plain break followup, for the reason
     * {@link #FOLLOWUP_BREAK_IF_POWER_CHANGED} is.
     */
    static final Pattern FOLLOWUP_BREAK_IF_DULL_OR_DAMAGED = Pattern.compile(
        "(?i)^If\\s+it\\s+is\\s+dull\\s+or\\s+has\\s+received\\s+damage,\\s+break\\s+it[.!]?$"
    );
    /**
     * "If it has received damage this turn, dull it and Freeze it." — 8-043H Lasswell. Anchored and
     * read ahead of the plain dull followups, which find their words inside this sentence.
     */
    static final Pattern FOLLOWUP_DULL_FREEZE_IF_DAMAGED = Pattern.compile(
        "(?i)^If\\s+it\\s+has\\s+received\\s+damage\\s+this\\s+turn,\\s+dull\\s+it\\s+and\\s+Freeze\\s+it[.!]?$"
    );
    /**
     * "If it has dealt damage to a Forward this turn, break it." — 28-028H Shiva. Anchored and read
     * ahead of the plain break for the reason {@link #FOLLOWUP_BREAK_IF_POWER_CHANGED} is.
     */
    static final Pattern FOLLOWUP_BREAK_IF_DEALT_DAMAGE_TO_FORWARD = Pattern.compile(
        "(?i)^If\\s+it\\s+has\\s+dealt\\s+damage\\s+to\\s+a\\s+Forward\\s+this\\s+turn,\\s+break\\s+it[.!]?$"
    );
    /**
     * "If it has entered the field other than from any player's hand this turn, break it." —
     * 28-064H Cactuar. Anchored and read ahead of the plain break for the same reason.
     */
    static final Pattern FOLLOWUP_BREAK_IF_ENTERED_NOT_FROM_HAND = Pattern.compile(
        "(?i)^If\\s+it\\s+has\\s+entered\\s+the\\s+field\\s+other\\s+than\\s+from\\s+any\\s+player's\\s+hand"
        + "\\s+this\\s+turn,\\s+break\\s+it[.!]?$"
    );
    /**
     * "If it blocked a Forward this turn, break it." — 30-058C Gladiator. Anchored and read ahead of
     * the plain break for the same reason.
     */
    static final Pattern FOLLOWUP_BREAK_IF_BLOCKED_FORWARD = Pattern.compile(
        "(?i)^If\\s+it\\s+(?:has\\s+)?blocked\\s+a\\s+Forward\\s+this\\s+turn,\\s+break\\s+it[.!]?$"
    );
    /**
     * "If it is dull, deal it 8000 damage." — 10-033L Squall, PR-155 Laguna. Anchored and read ahead
     * of the plain damage followup, which finds its words inside this sentence.
     */
    static final Pattern FOLLOWUP_DAMAGE_IF_DULL = Pattern.compile(
        "(?i)^If\\s+it\\s+is\\s+dull,\\s+deal\\s+it\\s+(?<amount>\\d+)\\s+damage[.!]?$"
    );
    /** A "choose …" whose followup is conditional on the pick: group {@code followup} is all that follows the choice. */
    static final Pattern CHOOSE_FOLLOWUP_IF_IT = Pattern.compile(
        "(?is)\\bchoose\\s[^.]*\\.\\s+(?<followup>If\\s+its?\\s.*)$"
    );
    /**
     * "If its power is [equal to or] less than [Name]'s power, break it." — 12-055C Dark Knight,
     * 13-133S The Crystal Exarch. Anchored and read ahead of the plain break for the same reason.
     * Groups: {@code orequal}, {@code name}. Matched against the followup, which it is the whole of.
     */
    static final Pattern FOLLOWUP_BREAK_IF_POWER_BELOW_SOURCE = Pattern.compile(
        "(?i)(?:^|(?<=[.]\\s))If\\s+its\\s+power\\s+is\\s+(?<orequal>equal\\s+to\\s+or\\s+)?less\\s+than\\s+(?<name>[^,]+?)'s\\s+power"
        + ",\\s+break\\s+it[.!]?$"
    );
    /**
     * "If it has N power or less, break it. If you control &lt;condition&gt;, break it regardless
     * of its power instead." — 3-102R Odin, the corpus's only printing of a power-gated break with
     * a control condition that lifts the gate.
     *
     * <p>Two sentences read as one clause, for the reason its sibling above gives and then some:
     * both act on the same chosen Forward, and "instead" makes the second a replacement for the
     * first's test rather than a second break. Left to the plain break followup, {@code find()}
     * matched "break it" in the first sentence and broke whatever was chosen — so the card ignored
     * its power gate <em>and</em> the condition that lifts it, and was strictly stronger than
     * printed against every Forward on the table.
     * Groups: {@code power}, {@code cond}.
     */
    static final Pattern FOLLOWUP_BREAK_IF_POWER_CONTROL_GATED_INSTEAD = Pattern.compile(
        "(?i)^If\\s+(?:it|they)\\s+(?:has|have)\\s+(?<power>\\d+)\\s+power\\s+or\\s+less,\\s+" +
        "break\\s+(?:it|them)[.!]\\s+" +
        "If\\s+you\\s+control\\s+(?<cond>.+?),\\s+break\\s+(?:it|them)\\s+regardless\\s+of\\s+" +
        "(?:its|their)\\s+power\\s+instead[.!]?\\s*$"
    );
    /**
     * The board-wide form of the followup below: "All the Forwards' power become N until the end
     * of the turn." — 15-053H Diabolos's upgraded branch, and the corpus's only printing of it.
     *
     * <p>Must be checked ahead of {@link #FOLLOWUP_POWER_BECOMES}: that one scans with
     * {@code find()} and neither of its arms matches this wording, but the two describe the same
     * act at different scopes and reading them in the wrong order would set one Forward's power
     * where the card sets every Forward's.
     * Group: {@code power}.
     */
    static final Pattern FOLLOWUP_ALL_FORWARDS_POWER_BECOMES = Pattern.compile(
        "(?i)^All\\s+(?:the\\s+)?Forwards?'?s?\\s+powers?\\s+becomes?\\s+(?<power>\\d+)\\s+" +
        "until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$"
    );
    /**
     * "Its/their power becomes N until the end of the turn", in either word order: the duration
     * may trail the clause or lead it ("Until the end of the turn, its power becomes 1000." —
     * 5-062L Diabolos's second option and 3-066R Barbariccia, the corpus's only two printings of
     * the fronted form). Both arms are required to state the duration, because "its power becomes
     * N" with no duration is a permanent change and a different effect.
     *
     * <p>Group {@code power} for the trailing form, {@code powerFront} for the fronted one; read
     * them with {@link ActionResolver#powerBecomesAmount}, since only one can be set per match.
     */
    static final Pattern FOLLOWUP_POWER_BECOMES = Pattern.compile(
        "(?i)(?:" +
            "(?:its?|their)\\s+power\\s+becomes?\\s+(?<power>\\d+)\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn" +
        "|" +
            "until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+(?:its?|their)\\s+power\\s+becomes?\\s+(?<powerFront>\\d+)" +
        ")[.!]?"
    );
    /**
     * Matches "Until the end of the turn, it/they loses/lose [N power] [and traits]".
     * <ul>
     *   <li>Group 1 — optional numeric power amount</li>
     *   <li>Group 2 — optional traits string</li>
     * </ul>
     * One of the two must be there: a loss of anything else is not this one.
     * A loss "for each" anything is a multiplied one, so the sentence is refused rather than read
     * as its flat N: the counts this engine reads are {@link #FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH}
     * and its siblings, all checked first.
     */
    static final Pattern FOLLOWUP_POWER_REDUCE_UNTIL = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?:it|they)\\s+loses?\\s+(?![^.]*\\bfor\\s+each\\b)" +
        "(?=\\d+\\s+power|Haste|First\\s+Strike|Brave)" +
        "(?:(\\d+)\\s+[Pp]ower)?" +
        "((?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)"
    );
    /**
     * "Until the end of the turn, it loses N power and [Self] gains +M power." — the payoff of
     * 20-112C Frimelda, which takes from the chosen Forward and gives to herself. Anchored: read by
     * {@link #FOLLOWUP_POWER_REDUCE_UNTIL} under {@code find()}, the gain was dropped. Groups
     * {@code loss}, {@code self}, {@code gain}.
     */
    static final Pattern FOLLOWUP_POWER_REDUCE_UNTIL_AND_SELF_GAINS = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+it\\s+loses\\s+(?<loss>\\d+)\\s+power\\s+" +
        "and\\s+(?<self>.+?)\\s+gains\\s+\\+(?<gain>\\d+)\\s+power[.!]?\\s*$"
    );
    /** Matches "Until [of] the end of [the] turn, it/they loses N power for each card in your hand." */
    /**
     * The same reduction with a draw in front of it: "Draw N card(s). Then, until the end of the
     * turn, it loses M power for each card in your hand." — 12-108C Remora.
     *
     * <p>Read off the whole followup rather than after the sentence split, and given a branch of
     * its own rather than left to the plain reduction plus a secondary, because the order is the
     * point: the card drawn is in hand before the hand is counted, so the draw is worth M power of
     * reduction on top of whatever the hand already held. Split apart, the reduction ran against
     * the smaller hand — when it ran at all.
     * Groups: {@code draw}, {@code amount}.
     */
    static final Pattern FOLLOWUP_DRAW_THEN_POWER_REDUCE_FOR_EACH_HAND = Pattern.compile(
        "(?i)^Draw\\s+(?<draw>\\d+)\\s+cards?[.!]\\s*Then\\s*,?\\s*" +
        "until\\s+(?:of\\s+)?(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?:it|they)\\s+loses?\\s+(?<amount>\\d+)\\s+power\\s+for\\s+each\\s+card\\s+in\\s+your\\s+hand[.!]?\\s*$"
    );
    static final Pattern FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_HAND = Pattern.compile(
        "(?i)Until\\s+(?:of\\s+)?(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?:it|they)\\s+loses?\\s+(\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+card\\s+in\\s+your\\s+hand[.!]?"
    );
    /**
     * Matches either word order of the "loses N power for each [state] [Element] [Type]
     * you control / opponent controls" followup (the reduce counterpart of
     * {@link #FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH}):
     * <ul>
     *   <li>"Until end of turn, it loses N power for each [Element] Type you control."</li>
     *   <li>"It loses N power for each [Element] Type you control until end of turn."</li>
     *   <li>"It loses N power for each dull Character opponent controls until end of turn."</li>
     * </ul>
     * Groups: {@code amount}/{@code state}/{@code element}/{@code chartype}/{@code opp} for the
     * until-prefix order, the same names suffixed {@code 2} for the suffix order. All named —
     * {@code amount} and {@code amount2} used to be read by index, which broke the moment the
     * state and controller groups were added in front of them.
     *
     * <p>The state adjective and the opponent-side controller are only ever read together
     * (2-133R C&ucirc;chulainn, the Impure is the sole printing of either), because the counting
     * surface has no self-side call taking a card state — see the guard in the handlers.
     */
    /**
     * Matches "It loses N power for each attacking Forward until the end of the turn." — 12-105L
     * Yuna, whose party-attack trigger scales with the size of the party it fired on.
     *
     * <p>Separate from {@link #FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH} rather than another branch of
     * it: every alternative there counts a field the text names a controller for ("you control",
     * "opponent controls"), and what is counted here is the attacking party, which is neither.
     *
     * <p>Must be checked before {@link #FOLLOWUP_POWER_REDUCE_BARE}, which finds "it loses 4000
     * power" inside this sentence and would apply a flat reduction, dropping the multiplier.
     */
    /**
     * Matches "It loses N power for each CP required to cast that Summon until the end of the
     * turn." — 17-137S Rydia, whose cast-a-Summon trigger scales with what was cast.
     *
     * <p>Separate from {@link #FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH} for the reason its attacker
     * sibling is: what is counted is neither a field nor a controller, but the cost of the card
     * whose cast woke the ability.
     *
     * <p>Must be checked before {@link #FOLLOWUP_POWER_REDUCE_BARE}, which finds "it loses 1000
     * power" inside this sentence and would apply a flat reduction, dropping the multiplier.
     */
    static final Pattern FOLLOWUP_POWER_REDUCE_FOR_EACH_CAST_SUMMON_CP = Pattern.compile(
        "(?i)^(?:it|they)\\s+loses?\\s+(?<amount>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+CP\\s+" +
        "required\\s+to\\s+cast\\s+that\\s+Summon\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$"
    );
    static final Pattern FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_ATTACKER = Pattern.compile(
        "(?i)^(?:it|they)\\s+loses?\\s+(?<amount>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+attacking\\s+" +
        "Forward\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$"
    );
    static final Pattern FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH = Pattern.compile(
        "(?i)(?:" +
            "Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
            "(?:it|they)\\s+loses?\\s+(?<amount>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+" +
            "(?:(?<state>dull|active|damaged)\\s+)?" +
            "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
            "(?<chartype>Forwards?|Backups?|Monsters?|Characters?)\\s+" +
            "(?:you\\s+control|(?<opp>(?:your\\s+)?opponent)\\s+controls)" +
        "|" +
            "(?:it|they)\\s+loses?\\s+(?<amount2>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+" +
            "(?:(?<state2>dull|active|damaged)\\s+)?" +
            "(?:(?<element2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
            "(?<chartype2>Forwards?|Backups?|Monsters?|Characters?)\\s+" +
            "(?:you\\s+control|(?<opp2>(?:your\\s+)?opponent)\\s+controls)" +
            "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn" +
        ")[.!]?"
    );
    /**
     * "Until the end of the turn, it loses N power for each &lt;count&gt;." for the counts
     * {@link #FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH} has no controller for:
     * <ul>
     *   <li>{@code eitherType} — a type either player controls (23-103C Quina)</li>
     *   <li>{@code diffType} — the different Elements among a type you control (23-107L Frimelda)</li>
     *   <li>{@code selfDmg} — the points of damage you have received (19-093H Strago)</li>
     *   <li>{@code counter} / {@code holder} — Counters of a name on a card, which only the card
     *       itself may be (14-083C Fachan, read after its cost has put it into the Break Zone)</li>
     *   <li>{@code crystal} — the 《C》 you have (24-114H)</li>
     *   <li>{@code jobOr} / {@code nameOr} — "Job X or Card Name Y you control" (14-092C)</li>
     *   <li>{@code job} [{@code jobType}] — "Job X [type] you control" (13-123L, 16-100L)</li>
     *   <li>{@code category} {@code catType} — "Category X type you control" (19-137S, 30-118H)</li>
     * </ul>
     * Anchored end to end. {@link #FOLLOWUP_POWER_REDUCE_UNTIL} refuses any "for each" it reaches.
     */
    static final Pattern FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_COUNT = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+(?:it|they)\\s+loses?\\s+" +
        "(?<amount>\\d+)\\s+power\\s+for\\s+each\\s+(?:" +
            "(?<eitherType>Forwards?|Backups?|Monsters?|Characters?)\\s+either\\s+player\\s+controls" +
            "|different\\s+Elements?\\s+among\\s+(?<diffType>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control" +
            "|(?<selfDmg>point\\s+of\\s+damage\\s+you\\s+have\\s+received)" +
            "|(?<crystal>《C》\\s+you\\s+have)" +
            // The union ahead of the plain Job, whose reluctant name would otherwise take
            // "Dragoon or Card Name Dragoon" whole as one Job nobody has.
            "|Job\\s+(?<jobOr>[^.]+?)\\s+or\\s+Card\\s+Name\\s+(?<nameOr>[^.]+?)\\s+you\\s+control" +
            "|Job\\s+(?<job>[^.]+?)(?:\\s+(?<jobType>Forwards?|Backups?|Monsters?|Characters?))?\\s+you\\s+control" +
            "|Category\\s+(?<category>\\S+)\\s+(?<catType>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control" +
            "|(?<counter>[A-Za-z][\\w'-]*(?:\\s+[A-Za-z][\\w'-]*)*?)\\s+Counters?\\s+placed\\s+on\\s+(?<holder>[^.]+?)" +
        ")[.!]?$"
    );
    /** Matches "it/they loses N power" with no timing qualifier — implied EOT in former/latter context. */
    static final Pattern FOLLOWUP_POWER_REDUCE_BARE = Pattern.compile(
        "(?i)(?:it|they)\\s+loses?\\s+(\\d+)\\s+[Pp]ower[.!]?"
    );
    /**
     * Matches standalone "Until the end of the turn, &lt;subject&gt; loses [N power] [and traits]".
     * <ul>
     *   <li>Group {@code subject} — card name or pronoun before "loses"</li>
     *   <li>Group {@code amount}  — optional numeric power amount</li>
     *   <li>Group {@code traits}  — optional traits string</li>
     * </ul>
     */
    static final Pattern STANDALONE_POWER_REDUCE_UNTIL = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn\\s*,\\s+" +
        "(?<subject>.+?)\\s+loses?\\s+" +
        "(?:(?<amount>\\d+)\\s+[Pp]ower)?" +
        "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "[.\\s]*$"
    );

    // =========================================================================================
    // Mass field effects
    // =========================================================================================
    /**
     * Matches a mass ACTIVATE whose payoff counts what it woke up: "&lt;sweep&gt;. When N or more
     * dull Characters are activated by this effect, draw M card(s)." — 19-102L Refia.
     *
     * <p>Group {@code sweep} is handed back to {@link ActionResolverFieldAbility#tryParseAllFieldEffect}
     * rather than re-parsed here, so the two sentences cannot describe different sweeps. Groups
     * {@code threshold} and {@code draw} are captured rather than fixed at 4 and 1 because nothing
     * about the wording makes those numbers special.
     */
    static final Pattern ALL_FIELD_ACTIVATE_THEN_DRAW = Pattern.compile(
        "(?i)^(?<sweep>Activate\\s+all\\s+.+?)[.!]\\s*" +
        "When\\s+(?<threshold>\\d+)\\s+or\\s+more\\s+dull\\s+Characters?\\s+are\\s+activated\\s+" +
        "by\\s+this\\s+effect,\\s*draw\\s+(?<draw>\\d+)\\s+cards?[.!]?$");

    /**
     * Splits "Job X" out of a sweep's "other than …" clause, so the exclusion can be routed to
     * {@code excludeJob} rather than to {@code excludeName}. 29-027L Shantotto's "dull and Freeze
     * all the Characters other than Job Mage" is the corpus's one printing.
     */
    static final Pattern SWEEP_EXCLUDE_JOB = Pattern.compile("(?i)^Job\\s+(?<job>.+)$");

    /**
     * What may follow a sweep's match without being an unread qualifier: a bare "instead", which
     * belongs to the replacement construction around the sweep rather than to the sweep. Read by
     * {@code ActionResolverFieldAbility.clauseReadWhole}.
     */
    static final Pattern SWEEP_TRAILING_INSTEAD = Pattern.compile("(?i)^instead\\s*[.!]?$");

    /**
     * The unconditional twin of {@link #ALL_FIELD_ACTIVATE_THEN_DRAW}: a sweep and a draw joined
     * by a plain "and", with no threshold counting what the sweep did. 11-035R Setzer's even
     * branch ("activate all Characters other than Setzer you control and draw 2 cards") and
     * 17-102L Hooded Man's ("activate all the Backups you control and draw 1 card") are the two
     * printings.
     *
     * <p>Anchored end to end, and the sweep half is handed back to {@code tryParseAllFieldEffect}
     * rather than re-read here, so the two can never describe different sweeps — the same reason
     * the threshold twin above does it. Under {@code find()} the sweep parser claimed the first
     * half of both printings and dropped the draw.
     */
    static final Pattern ALL_FIELD_EFFECT_AND_DRAW = Pattern.compile(
        "(?i)^(?<sweep>(?:Break|Activate|dull\\s+and\\s+freeze|dull|freeze)\\s+all\\s+.+?)" +
        "\\s+and\\s+draw\\s+(?<draw>\\d+)\\s+cards?[.!]?$",
        Pattern.DOTALL);

    /**
     * Matches mass-effect actions on all field cards of a given type:
     * "[action] all [the] [element] [targets] [of cost X [or less|more]] [other than cost Y] [control]"
     * <ul>
     *   <li>Group {@code action}      — "Break", "dull", "freeze", "dull and freeze", or "Activate"</li>
     *   <li>Group {@code element}     — optional element name</li>
     *   <li>Group {@code targets}     — "Forwards", "Backups", "Forwards and Monsters", or "Characters"</li>
     *   <li>Group {@code cost}        — optional CP cost value (inclusive filter)</li>
     *   <li>Group {@code costcmp}     — optional comparison: "less" or "more"</li>
     *   <li>Group {@code excludecost} — optional exact cost to exclude, from "other than cost N"</li>
     *   <li>Group {@code control}     — optional: "opponent controls" or "you control"</li>
     * </ul>
     */
    /**
     * G'raha Tia 27-044L: "reveal the top N cards of your deck. Return them to the bottom of your
     * deck in any order. If there were A or more different Elements among the revealed cards,
     * &lt;first&gt;. If there were B or more, also &lt;second&gt;. If there were C or more, also
     * &lt;third&gt;."
     *
     * <p>All five sentences in one pattern because they are one effect: the reveal produces a
     * number, and every sentence after it is a threshold on that number. Split up, each tier is a
     * bare clause with nothing to test — which is exactly what {@code parse()} did with them when
     * this text had no reader, claiming a tier out of the middle under {@code find()} and running
     * it with no threshold in front of it.
     *
     * <p>The two later tiers are optional so a printing that states fewer still reads, and their
     * effects say "also": the tiers are cumulative, not exclusive, so meeting the highest pays out
     * all three. Groups: {@code reveal}; {@code t1}/{@code e1}, {@code t2}/{@code e2},
     * {@code t3}/{@code e3}.
     */
    static final Pattern REVEAL_TOP_N_TIERED_BY_DISTINCT_ELEMENTS = Pattern.compile(
        "(?i)^reveal\\s+the\\s+top\\s+(?<reveal>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]\\s*" +
        "Return\\s+them\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck\\s+in\\s+any\\s+order[.!]\\s*" +
        "If\\s+there\\s+were\\s+(?<t1>\\d+)\\s+or\\s+more\\s+different\\s+Elements\\s+among\\s+" +
        "the\\s+revealed\\s+cards,\\s*(?<e1>[^.!]+)[.!]\\s*" +
        "(?:If\\s+there\\s+were\\s+(?<t2>\\d+)\\s+or\\s+more,\\s*also\\s+(?<e2>[^.!]+)[.!]\\s*)?" +
        "(?:If\\s+there\\s+were\\s+(?<t3>\\d+)\\s+or\\s+more,\\s*also\\s+(?<e3>[^.!]+)[.!]\\s*)?$",
        Pattern.DOTALL
    );
    /**
     * "Remove all [the] &lt;types&gt; [on the field] [&lt;control&gt;] [other than &lt;name&gt;]
     * [and all cards in &lt;whose&gt; Break Zone] from the game." — the total sweeps, which
     * {@link #ALL_FIELD_EFFECT_PATTERN} cannot read: its action word is the first thing on the
     * line, and these say what they do in two pieces with every filter in between.
     *
     * <p>Anchored end to end, unlike its neighbour, and that is the point. The whole family was
     * being claimed by {@link #REMOVE_NAMED_FROM_GAME} under {@code find()}, which read the filter
     * phrase as a card name, looked for a card called "all the Forwards" on the field and removed
     * nothing — a parse that reported success and did nothing at all. A sweep that takes the board
     * is the last effect that should be read out of the middle of a sentence.
     *
     * <p>Covers Shantotto 1-107L and 22-118H, Exdeath 3-100L's Grand Cross, and the third tier of
     * G'raha Tia 27-044L. Groups: {@code targets}, {@code control}, {@code exclude}, {@code bz}
     * — the last present only when the sentence also empties a Break Zone, {@code "the"} meaning
     * both of them.
     */
    static final Pattern REMOVE_ALL_FIELD_FROM_GAME = Pattern.compile(
        "(?i)^Remove\\s+all\\s+(?:the\\s+)?" +
        "(?<targets>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Monsters?|Characters?)" +
        "(?:\\s+on\\s+the\\s+field)?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "(?:\\s+other\\s+than\\s+(?<exclude>[^.!]+?))?" +
        "(?:\\s+and\\s+all\\s+(?:the\\s+)?cards\\s+in\\s+(?<bz>your\\s+opponent's|the)\\s+Break\\s+Zone)?" +
        "\\s+from\\s+the\\s+game[.!]?$"
    );
    /**
     * "Name 1 card type. Remove all the cards of named card type in your opponent's Break Zone
     * from the game." — Baron Guardsman 17-072H, the corpus's one printing.
     *
     * <p>Both sentences in one pattern because the second cannot be read without the first: "named
     * card type" refers to an answer nothing else in the chain holds. Reached through the optional
     * cost parser, which strips the "you may pay 《Earth》. When you do so," in front of it.
     */
    static final Pattern NAME_CARD_TYPE_REMOVE_OPP_BZ_FROM_GAME = Pattern.compile(
        "(?i)^name\\s+1\\s+card\\s+type[.!]\\s*Remove\\s+all\\s+(?:the\\s+)?cards\\s+of\\s+" +
        "named\\s+card\\s+type\\s+in\\s+your\\s+opponent's\\s+Break\\s+Zone\\s+from\\s+the\\s+game[.!]?$"
    );
    /**
     * A sweep of two groups, each with its own side: 15-097H Feolthanos's "break all the Forwards
     * opponent controls and all the Backups you control". {@link #ALL_FIELD_EFFECT_PATTERN} reads
     * one group and one side, so it stopped at the first "controls" and dropped the rest.
     *
     * <p>Each half must end on its control clause. That is what tells this apart from a single
     * group whose type list happens to contain "and" — "all the Forwards and Monsters opponent
     * controls" has no side before its "and", so it is never split here.
     *
     * <p>Groups: {@code action}; {@code first}, {@code second} — each half's filter and side.
     */
    static final Pattern ALL_FIELD_EFFECT_TWO_SIDED = Pattern.compile(
        "(?i)^(?<action>Break|Activate|dull\\s+and\\s+freeze|dull|freeze)\\s+all\\s+(?:the\\s+)?" +
        "(?<first>[^.!]+?\\s+(?:(?:your\\s+)?opponent\\s+controls?|you\\s+control))" +
        "\\s+and\\s+all\\s+(?:the\\s+)?" +
        "(?<second>[^.!]+?\\s+(?:(?:your\\s+)?opponent\\s+controls?|you\\s+control))\\s*[.!]?$"
    );
    /**
     * "[sweep sentence] [Until the end of the turn,] They gain [grant] [until the end of the turn].
     * [rest]" — 17-017H Sabin, 5-099H Illua. The sweep must be one sentence. The grant is either
     * plain ({@code grant}) or a quotation ({@code quoted}, 17-016L Hien's "This Forward can attack
     * twice in the same turn."), whose own period sits inside the quotes.
     * Groups: {@code sweep}, {@code grant} or {@code quoted}, {@code rest}.
     */
    static final Pattern SWEEP_THEN_THEY_GAIN = Pattern.compile(
        "(?i)^(?<sweep>(?:Activate|Dull\\s+and\\s+Freeze|Dull|Freeze)\\s+all\\b[^.!\"]*[.!])\\s*" +
        "(?:Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?They\\s+gain\\s+" +
        "(?:\"(?<quoted>[^\"]+)\"|(?<grant>[^.!\"]+?)(?:\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?[.!])" +
        "\\s*(?<rest>.*)$"
    );
    /** Hien's quoted grant: "This Forward can attack twice in the same turn." */
    static final Pattern THEY_GAIN_ATTACK_TWICE = Pattern.compile(
        "(?i)^This\\s+Forward\\s+can\\s+attack\\s+twice\\s+in\\s+the\\s+same\\s+turn[.!]?$"
    );
    /**
     * "[head sentence(s)] Your opponent discards N card(s) [from their hand]." — 24-026H Zalera's
     * options, 23-117L Chaos. The head ends on a sentence terminator. Groups: {@code head}, {@code count}.
     */
    static final Pattern EFFECT_THEN_OPPONENT_DISCARD = Pattern.compile(
        "(?i)^(?<head>.+[.!])\\s*Your\\s+opponent\\s+discards\\s+(?<count>\\d+)\\s+cards?" +
        "(?:\\s+from\\s+(?:his/her|their)\\s+hand)?[.!]?$"
    );
    /** What follows a sweep in "[sweep] and [effect]" (23-121L Cait Sith). Group {@code tail}. */
    static final Pattern SWEEP_AND_TAIL = Pattern.compile("(?i)^\\s+and\\s+(?<tail>[^.!]+[.!]?)\\s*$");
    /** The power form of {@link #SWEEP_THEN_THEY_GAIN}'s grant: "+2000 power". Group {@code amount}. */
    static final Pattern THEY_GAIN_POWER = Pattern.compile("(?i)^\\+(?<amount>\\d+)\\s+power$");
    /** The two readings of "Job Dancer and Card Name Dancer" in a sweep's Job group (30-115R Mumor). Groups {@code job}, {@code name}. */
    static final Pattern SWEEP_JOB_AND_CARD_NAME = Pattern.compile("(?i)^(?<job>.+?)\\s+and(?:/or)?\\s+Card\\s+Name\\s+(?<name>.+)$");
    /** The keyword form: a list of Haste / First Strike / Brave and nothing else. */
    static final Pattern THEY_GAIN_KEYWORDS = Pattern.compile(
        "(?i)^(?:Haste|First\\s+Strike|Brave)(?:(?:\\s*,\\s*(?:and\\s+)?|\\s+and\\s+)(?:Haste|First\\s+Strike|Brave))*$"
    );
    static final Pattern ALL_FIELD_EFFECT_PATTERN = Pattern.compile(
        "(?i)(?<action>Break|Activate|dull\\s+and\\s+freeze|dull|freeze)\\s+" +
        // "all the OTHER Forwards opponent controls" is never a sweep of its own: in all four
        // printings that word points back at a card an earlier sentence chose or had the opponent
        // select, and the effect is the complement of that pick. Every filter group below is
        // optional, so without this guard the pattern matched the bare "Dull and Freeze all the "
        // under find() with no target type and no side — 18-033R Yuna dulled and froze every
        // Forward on the table, her controller's included and the spared one with them, instead of
        // letting her opponent keep the one they selected.
        //
        // The guard sits in front of the optional "the", not behind it. Behind it, find() simply
        // declined to consume "the", read "all " followed by nothing, and matched anyway.
        "all\\s+(?!(?:the\\s+)?other\\b)(?:the\\s+)?" +
        // State filter, ahead of every other narrowing because that is where the printings put it:
        // "Break all the dull Backups", "break all the active Forwards". Every group below is
        // optional and the pattern does not anchor its end, so before this arm existed the regex
        // stopped at "all the ", matched with no target type and no side, and the sweep took both
        // players' whole boards — 12-023H and 15-097H broke every Character on the table, 11-037L
        // dulled and froze every one. The side restriction went with it: "control" trails
        // "targets", so a filter word the pattern could not read left the position short of
        // "opponent controls" too.
        //
        // "dull" is safe here despite also being an action word: the action alternation is matched
        // first, at the start of the text, so "Break all the dull Backups" reads action=Break.
        "(?:(?<state>dull|active)\\s+)?" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        // Same shape as the Job arm below, and terminated the same way. 2-092C Phantasmal
        // Harlequin's "break all the Card Name Phantasmal Harlequin you control" is a sweep of one
        // printing, not of the board — read as the latter it broke both players' entire fields.
        // The trailing space is consumed only when a target type follows, because "targets" has no
        // leading \s+ of its own but "control" does. Consuming it unconditionally read the name
        // correctly and then dropped "you control" — 2-092C broke both players' Harlequins.
        // "other\b" terminates both of these, or a Job/name runs straight through the sparing
        // clause that follows it: "Activate all the Job Moogle other than Nono you control" read
        // its job as "Moogle other than Nono", which matches no card, so the sweep did nothing at
        // all and Nono was spared only by accident.
        "(?:Card\\s+Name\\s+(?<name>.+?)(?=\\s+(?:Forwards?|Backups?|Characters?|you\\b|opponent\\b|other\\b)|\\s*[.!]?$)" +
        "(?:\\s+(?=Forwards?|Backups?|Characters?))?)?" +
        // The space before an explicit target type is consumed here for the same reason it is in
        // the Card Name arm above, and it was missing: "targets" has no leading \s+ of its own, so
        // "Break all the Job Dragoon Forwards" left the match sitting on that space, read no
        // target type, and swept as a job-only filter — which includes Backups. The word was
        // being dropped in silence, the sweep merely happened to stay on one side of the table.
        "(?:Job\\s+(?<job>.+?)(?=\\s+(?:Forwards?|Backups?|Characters?|you\\b|opponent\\b|other\\b)|\\s*[.!]?$)" +
        "(?:\\s+(?=Forwards?|Backups?|Characters?))?)?" +
        "(?<targets>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?)?" +
        "(?:\\s+with\\s+(?<trait>(?:Haste|First\\s+Strike|Brave)(?:\\s*(?:,\\s*(?:or\\s+)?|\\s+or\\s+)(?:Haste|First\\s+Strike|Brave))*))?" +
        // "and N" is a second exact cost, not a range: 5-063H Deathgaze breaks "the Characters of
        // cost 5 and 10 opponent controls" and nothing in between. The pattern used to stop at the
        // first cost and drop the second, along with the side restriction trailing it.
        // "of costs 2, 3, 5, 7, 11, and 13" (3-037H Zalera) is the same list, longer; its words are
        // kept whole in costlist and split in the parser.
        "(?:\\s+of\\s+costs?\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<costcmp>less|more)" +
        "|(?<costlist>(?:\\s*,\\s*\\d+)*,?\\s+and\\s+\\d+))?)?" +
        // A cost read off the board rather than printed: 2-043C Hurdy dulls "all the Forwards with a
        // cost equal to the number of Job Moogle you control". Its "you control" belongs to the count,
        // not to the sweep, so the arm consumes it before the control arm below can claim it — read
        // there, it would have restricted the sweep to Hurdy's own side.
        "(?:\\s+with\\s+a\\s+cost\\s+equal\\s+to\\s+the\\s+number\\s+of\\s+Job\\s+(?<costjob>.+?)\\s+you\\s+control)?" +
        "(?:\\s+other\\s+than\\s+cost\\s+(?<excludecost>\\d+))?" +
        // "other than <name>", the sparing clause 15 printings carry so a sweep does not take its
        // own source with it — "Activate all the Forwards other than Sabin you control". Without
        // this arm the regex ended at the target type, dropped the exclusion, and dropped the side
        // with it (control trails this position), so every one of those 15 swept both players'
        // whole boards and included the card that printed the ability. Ordered after the cost twin
        // so "other than cost 3" keeps reaching that one.
        "(?:\\s+other\\s+than\\s+(?!cost\\b)(?<excludename>[^.!]+?)" +
        "(?=\\s+(?:you\\s+control|(?:your\\s+)?opponent\\s+controls?)\\b|\\s*[.!]|\\s*$))?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        // Trails the control clause, unlike the trait filter above it: "break all the Forwards
        // opponent controls with a Doom Counter on them". Without this the regex ended at
        // "controls" and find() quietly discarded the restriction, breaking every Forward.
        // "N or more" is a threshold rather than a presence test, and "placed on" is the same
        // counter with a longer verb: 11-025H Orphan breaks "all Characters with 3 or more Doom
        // Counters placed on them". Read as the presence test, that would break every Character
        // carrying a single counter.
        "(?:\\s+with\\s+(?:(?<countermin>\\d+)\\s+or\\s+more|a|an|\\d+)\\s+(?<counter>[A-Za-z][A-Za-z ]*?)\\s+Counters?\\s+(?:placed\\s+)?on\\s+(?:it|them))?" +
        // A fixed power threshold, trailing the control clause as the counter arm does: 11-138S
        // Sephiroth dulls "all the Forwards opponent controls with 8000 power or less". Distinct
        // from the "power less than [card]" arm below, which compares against a card.
        "(?:\\s+with\\s+(?<powerval>\\d+)\\s+power\\s+or\\s+(?<powerdir>less|more))?" +
        // Same reason as the counter arm, and the same consequence: without it the regex ended at
        // "Forwards" and find() discarded "with power less than Titan, Lord of Crags", turning
        // 14-062L's sweep of everything smaller than itself into a break of every Forward on the
        // table — its controller's included, which is the opposite of what the card does.
        // Captured so tryParseAllFieldEffect can decline rather than honour it: the mass-effect
        // primitive it calls has no power filter to pass this to.
        "(?:\\s+with\\s+power\\s+(?<powercmp>less|more)\\s+than\\s+(?<powercard>[^.!]+?))?" +
        "[.!]?"
    );
    /**
     * 17-079L Shadow Lord: "name 1 Job. Break all the Forwards with named Job and Job Standard
     * Unit. When N or more Forwards are put from the field into the Break Zone by this effect,
     * [Self] deals you M point(s) of damage."
     *
     * <p>One pattern for all three sentences, because each needs the one before it: the sweep's
     * filter is the answer to the naming, and the damage counts what the sweep broke. Read apart,
     * the naming ran on its own and the other two were dropped.
     *
     * <p>"with named Job and Job Standard Unit" is read as two groups — Forwards with either Job.
     * Standard Unit is the Job the generic vanilla printings carry, so a Forward with both is all
     * but impossible and the "both" reading would break nothing.
     *
     * <p>Groups: {@code job} — the second, printed Job; {@code threshold}, {@code dmgcard},
     * {@code amount} — the payoff, when printed.
     */
    static final Pattern NAME_JOB_BREAK_NAMED_OR_JOB = Pattern.compile(
        "(?i)^name\\s+1\\s+Job[.!]\\s*Break\\s+all\\s+(?:the\\s+)?Forwards\\s+with\\s+(?:the\\s+)?named\\s+Job\\s+" +
        "and\\s+Job\\s+(?<job>[^.!]+?)[.!]" +
        "(?:\\s*When\\s+(?<threshold>\\d+)\\s+or\\s+more\\s+Forwards?\\s+are\\s+put\\s+from\\s+the\\s+field\\s+" +
        "into\\s+the\\s+Break\\s+Zone\\s+by\\s+this\\s+effect,\\s*(?<dmgcard>[^.!]+?)\\s+deals?\\s+you\\s+" +
        "(?<amount>\\d+)\\s+points?\\s+of\\s+damage[.!]?)?\\s*$"
    );
    /**
     * 14-062L Titan, Lord of Crags: "Break all the Forwards with power less than [Self]. When N or
     * more Forwards are put from the field into the Break Zone by this effect, [Self] deals your
     * opponent M point(s) of damage."
     *
     * <p>Anchored end to end, and both sentences read together, because the second one counts what
     * the first one did — splitting them would leave the payoff with no sweep to ask about. The
     * tail is optional so the sweep alone still parses if a printing ever states it without one.
     *
     * <p>Groups: {@code card} — the Forward whose power is the threshold, checked against the
     * carrier; {@code threshold}, {@code dmgcard}, {@code amount} — the payoff.
     */
    static final Pattern BREAK_FORWARDS_BELOW_SELF_POWER = Pattern.compile(
        "(?i)^Break\\s+all\\s+(?:the\\s+)?Forwards\\s+with\\s+power\\s+less\\s+than\\s+(?<card>[^.!]+?)[.!]" +
        "(?:\\s*When\\s+(?<threshold>\\d+)\\s+or\\s+more\\s+Forwards?\\s+are\\s+put\\s+from\\s+the\\s+field\\s+" +
        // Bounded on sentence punctuation rather than on a comma: the card naming itself here is
        // the same card whose name carries one ("Titan, Lord of Crags"), and [^,]+? cannot span it.
        "into\\s+the\\s+Break\\s+Zone\\s+by\\s+this\\s+effect,\\s*(?<dmgcard>[^.!]+?)\\s+deals?\\s+your\\s+" +
        "opponent\\s+(?<amount>\\d+)\\s+points?\\s+of\\s+damage[.!]?)?\\s*$"
    );
    /**
     * 8-135H Ark: "All the Forwards lose N power until the end of the turn. Draw 1 card for each
     * Forward whose power became 0 or less due to the previous effect." Anchored end to end: the
     * draw is counted off the loss, so neither sentence is read without the other.
     */
    static final Pattern ALL_FORWARDS_LOSE_POWER_DRAW_PER_ZEROED = Pattern.compile(
        "(?i)^All\\s+the\\s+Forwards\\s+lose\\s+(?<amount>\\d+)\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+" +
        "turn\\.\\s+Draw\\s+1\\s+card\\s+for\\s+each\\s+Forward\\s+whose\\s+power\\s+became\\s+0\\s+or\\s+less\\s+" +
        "due\\s+to\\s+the\\s+previous\\s+effect\\.?\\s*$"
    );
    /**
     * Matches "All [the] [element] Forwards/Backups/Characters [of cost N [or less|more]]
     * [you control | opponent controls] gain +N power until [the] end of [the] turn."
     * <ul>
     *   <li>Group {@code element}  — optional element name</li>
     *   <li>Group {@code targets}  — "Forwards", "Forwards and Monsters", etc.</li>
     *   <li>Group {@code trait}    — optional keyword filter, "with Haste or First Strike"</li>
     *   <li>Group {@code cost}     — optional CP cost value</li>
     *   <li>Group {@code costcmp}  — optional comparison: "less" or "more"</li>
     *   <li>Group {@code control}  — optional: "opponent controls" or "you control"</li>
     *   <li>Group {@code amount}   — power amount to add</li>
     * </ul>
     */
    static final Pattern ALL_FIELD_POWER_BOOST_PATTERN = Pattern.compile(
        // "All the Forwards …", "All Forwards …" and the article-only "The Forwards …" are one
        // effect; 2-072C Reddas prints the third. The article is required rather than the whole
        // lead-in being optional — with it optional, find() would start on any bare "Forwards".
        "(?i)(?:All\\s+(?:the\\s+)?|The\\s+)" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?<targets>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?)" +
        // Keyword filter, spelled and positioned exactly as ALL_FIELD_EFFECT_PATTERN's: ahead of
        // the cost and side clauses, because that is where 23-003C Kain prints it ("all the
        // Forwards with Haste or First Strike you control"). Without it the regex had no way past
        // "with", so the whole sentence went unread rather than half-read — but leaving it out is
        // not safe in general either: the clause names a narrower set than the sentence's subject,
        // and a pattern that ended at "Forwards" would have swept the lot under find().
        "(?:\\s+with\\s+(?<trait>(?:Haste|First\\s+Strike|Brave)" +
            "(?:\\s*(?:,\\s*(?:or\\s+)?|\\s+or\\s+)(?:Haste|First\\s+Strike|Brave))*))?" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<costcmp>less|more))?)?" +
        "(?:\\s+other\\s+than\\s+(?<excludename>.+?))?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+(?<verb>gains?|loses?)\\s+\\+?(?<amount>\\d+)\\s+[Pp]ower" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches the party-attack followup that boosts every Forward in the party that just formed
     * and attacked, in either of the two printed phrasings:
     * <ul>
     *   <li>"all Forwards in that party gain/lose +N power until [the] end of [the] turn."
     *       (Gippal +5000, Celestia / Chocobo 9-050C +1000)</li>
     *   <li>"[Self] and all the Forwards forming a party with it gain/lose +N power until [the]
     *       end of [the] turn." (Chocobo 1-075C / 4-062C +3000, Chocobo 1-076C +2000)</li>
     * </ul>
     * The two name the same set — the card forming the party is itself a member of it — so both
     * resolve through {@link GameContext#applyCurrentPartyForwardsPowerBoost} against the
     * recorded attacking party.  The subject of the second form is left unanchored rather than
     * matched against the card's name, so reprints and aliases are not excluded by a name that
     * no longer matches; the trigger has already established whose party attacked.
     * Groups: {@code verb}, {@code amount}.
     */
    /**
     * "all Forwards in that party gain "This Forward cannot be broken." until the end of the turn."
     * — the party-attack followup 15-134S Biggs prints after his draw. Anchored.
     */
    static final Pattern PARTY_FORWARDS_GAIN_CANNOT_BE_BROKEN = Pattern.compile(
        "(?i)^all\\s+(?:the\\s+)?Forwards?\\s+in\\s+that\\s+party\\s+gain\\s+[\"']This\\s+Forward\\s+cannot\\s+be\\s+" +
        "broken\\.?[\"']\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$"
    );
    static final Pattern PARTY_FORWARDS_POWER_BOOST_PATTERN = Pattern.compile(
        "(?i)(?:all\\s+Forwards?\\s+in\\s+that\\s+party" +
        "|[A-Za-z][^.,]*?\\s+and\\s+all\\s+the\\s+Forwards?\\s+forming\\s+a\\s+party\\s+with\\s+it)\\s+" +
        "(?<verb>gains?|loses?)\\s+\\+?(?<amount>\\d+)\\s+[Pp]ower" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "All [the] Forwards of the same Element as [Card Name] X you control
     * gain +N power until [the] end of [the] turn."
     * Groups: {@code name}, {@code control}, {@code verb}, {@code amount}.
     */
    static final Pattern ALL_FORWARDS_SAME_ELEMENT_AS_NAMED_POWER_BOOST = Pattern.compile(
        "(?i)All\\s+(?:the\\s+)?Forwards?\\s+of\\s+the\\s+same\\s+Element\\s+as\\s+" +
        "(?:Card\\s+Name\\s+)?(?<name>[A-Za-z][A-Za-z0-9\\s''\\-]*?)\\s+" +
        "(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control)\\s+" +
        "(?<verb>gains?|loses?)\\s+\\+?(?<amount>\\d+)\\s+[Pp]ower" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "All Job X and Card Name Y [you control | opponent controls]
     * gain +N power until [the] end of [the] turn."
     * Groups: {@code job}, {@code cardname}, {@code control}, {@code verb}, {@code amount}.
     */
    static final Pattern ALL_FIELD_JOB_CARDNAME_POWER_BOOST_PATTERN = Pattern.compile(
        "(?i)All\\s+Job\\s+(?<job>[\\w][\\w\\s]*?)\\s+and\\s+Card\\s+Name\\s+(?<cardname>[\\w][\\w\\s]*?)\\s+" +
        "(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control)\\s+" +
        "(?<verb>gains?|loses?)\\s+\\+?(?<amount>\\d+)\\s+[Pp]ower" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "Until the end of the turn, all the Job X Forwards and Card Name Y Forwards you
     * control gain +N power, [Keywords] and "[granted ability]"." -- Tenzen 24-115R.
     *
     * <p>Three payloads on one filtered set, which is what separates it from every neighbour:
     * {@link #ALL_FIELD_JOB_CARDNAME_POWER_BOOST_PATTERN} reads the same job-or-name pairing but
     * stops at the power, and {@link #ALL_FIELD_JOB_KEYWORD_GRANT_PATTERN} reads keywords but only
     * off a Job. Splitting Tenzen across the two would have applied each half to a different set.
     *
     * <p>The "and" between the two filters is a disjunction, not a conjunction -- a Forward
     * qualifies by Job <em>or</em> by name, which is how every printing in this family reads and
     * what {@code applyMassFieldJobCardNamePowerBoost} already implements.
     *
     * <p>{@code granted} is captured but not spelled out here, and the parser refuses a quotation
     * the engine cannot actually apply. An unreadable grant then leaves the whole sentence
     * unclaimed and visibly unhandled, rather than resolving with its third payload dropped.
     *
     * <p>Groups: {@code job}, {@code cardname}, {@code targets}, {@code control}, {@code amount},
     * {@code keywords} (optional), {@code granted} (optional).
     */
    static final Pattern UNTIL_EOT_ALL_JOB_CARDNAME_GAIN_POWER_TRAITS_ABILITY = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+" +
        "all\\s+(?:the\\s+)?Job\\s+(?<job>[A-Za-z][A-Za-z\\s'\\-]*?)\\s+" +
        "(?<targets>Forwards?|Characters?)\\s+and\\s+" +
        "Card\\s+Name\\s+(?<cardname>[A-Za-z][A-Za-z\\s'\\-]*?)\\s+" +
        "(?:Forwards?|Characters?)\\s+" +
        "(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control)\\s+" +
        "gains?\\s+\\+?(?<amount>\\d+)\\s+[Pp]ower" +
        "(?:,\\s*(?<keywords>(?:Haste|First\\s+Strike|Brave)" +
            "(?:,?\\s+(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*))?" +
        "(?:\\s+and\\s+\"(?<granted>[^\"]+)\")?" +
        "\\s*[.!]?\\s*$"
    );

    /**
     * Matches "[The] Card Name X [Forward] and Card Name Y [Forward] [you control | opponent controls]
     * gain +N power until [the] end of [the] turn."
     * Groups: {@code name1}, {@code name2}, {@code control}, {@code verb}, {@code amount}.
     */
    static final Pattern TWO_CARD_NAMES_POWER_BOOST_PATTERN = Pattern.compile(
        "(?i)(?:The\\s+)?Card\\s+Name\\s+(?<name1>[\\w][\\w\\s''\\-]*?)" +
        "(?:\\s+(?:Forwards?|Backups?|Monsters?|Characters?))?" +
        "\\s+and\\s+Card\\s+Name\\s+(?<name2>[\\w][\\w\\s''\\-]*?)" +
        "(?:\\s+(?:Forwards?|Backups?|Monsters?|Characters?))?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+(?<verb>gains?|loses?)\\s+\\+?(?<amount>\\d+)\\s+[Pp]ower" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "All [the] Job X Forwards/Backups/Characters [other than &lt;name&gt;]
     * [you control | opponent controls] gain +N power until [the] end of [the] turn."
     * Groups: {@code job}, {@code targets}, {@code excludename}, {@code control}, {@code verb},
     * {@code amount}.
     *
     * <p>The exclusion is spelled and positioned exactly as
     * {@link #ALL_FIELD_POWER_BOOST_PATTERN}'s — between the filters and the side clause, which is
     * where 10-126R Rikken prints it ("all the Job Sky Pirate Forwards other than Rikken you
     * control"). Each qualifier had a home before it was added: the Job filter here, the exclusion
     * on the general pattern, and neither pattern would take both, so a card printing the pair went
     * unread rather than half-read.
     */
    static final Pattern ALL_FIELD_JOB_POWER_BOOST_PATTERN = Pattern.compile(
        "(?i)All\\s+(?:the\\s+)?Job\\s+(?<job>[A-Za-z][A-Za-z\\s''\\-]*?)\\s+" +
        "(?<targets>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?)" +
        "(?:\\s+other\\s+than\\s+(?<excludename>.+?))?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+(?<verb>gains?|loses?)\\s+\\+?(?<amount>\\d+)\\s+[Pp]ower" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "All [the] Card Name X Forwards/Backups/Characters [you control | opponent controls]
     * gain +N power until [the] end of [the] turn." — 25-063C SOLDIER Candidate, who pumps his own
     * copies.
     * Groups: {@code cardname}, {@code targets}, {@code control}, {@code verb}, {@code amount}.
     *
     * <p>The Card Name twin of {@link #ALL_FIELD_JOB_POWER_BOOST_PATTERN}, kept as its own pattern
     * rather than an optional arm on that one so neither can reach the other's filter. Both feed
     * {@code applyMassFieldJobCardNamePowerBoost}, which takes the two filters as a disjunction and
     * ignores a null one — so each spells only the half it prints.
     *
     * <p>The name class admits digits and parentheses that the Job class does not: card names carry
     * them ("Moogle (XIV)") and Jobs do not.
     */
    static final Pattern ALL_FIELD_CARDNAME_POWER_BOOST_PATTERN = Pattern.compile(
        "(?i)All\\s+(?:the\\s+)?Card\\s+Name\\s+(?<cardname>[A-Za-z][A-Za-z0-9\\s''\\-()]*?)\\s+" +
        "(?<targets>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?)" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+(?<verb>gains?|loses?)\\s+\\+?(?<amount>\\d+)\\s+[Pp]ower" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "All [the] Job X [targets] [you control | opponent controls]
     * gain Keyword[, ...] until end of turn."
     * Groups: {@code job}, {@code targets} (optional), {@code control}, {@code keywords}.
     */
    static final Pattern ALL_FIELD_JOB_KEYWORD_GRANT_PATTERN = Pattern.compile(
        "(?i)All\\s+(?:the\\s+)?Job\\s+(?<job>[A-Za-z][A-Za-z\\s''\\-]*?)" +
        "(?:\\s+(?<targets>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?))?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+gains?\\s+(?<keywords>(?:(?:Haste|First\\s+Strike|Brave)(?:\\s*[,]?\\s*(?:and\\s+)?)?)+)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "All [the] [element] [Category X] [targets] [of cost N [or less|more]]
     * [you control | opponent controls] gain Keyword[, Keyword2, ...] until end of turn."
     * Groups: {@code element}, {@code category}, {@code targets}, {@code cost}, {@code costcmp},
     * {@code control}, {@code keywords}.
     */
    static final Pattern ALL_FIELD_KEYWORD_GRANT_PATTERN = Pattern.compile(
        "(?i)All\\s+(?:the\\s+)?" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?<targets>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?)" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<costcmp>less|more))?)?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+gains?\\s+(?<keywords>(?:(?:Haste|First\\s+Strike|Brave)(?:\\s*[,]?\\s*(?:and\\s+)?)?)+)" +
        "\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?"
    );
    /**
     * Matches "[Until the end of the turn,] All [the] [element] [targets] [you control] gain
     * "&lt;quoted protection&gt;"[ and "&lt;another&gt;"] [until the end of the turn]." — the
     * board-wide twin of the single-target grant {@link #FOLLOWUP_CANNOT_BECOME_DULL_BY_OPP}
     * reads. 10-076H Titan's third option and 23-039R Asura print it in opposite word orders, so
     * the duration is accepted at either end; one of the two positions must be filled, which is
     * what keeps this off a permanent printed field ability of the same shape.
     *
     * <p>{@code grants} is the whole quoted blob, delimiters included, because the two printings
     * do not quote the same way — Titan uses single quotes, which are also the apostrophe in
     * "your opponent's" and so cannot be split on. {@link ActionResolver#grantedProtectionTraits}
     * takes it apart and declines any grant that is not a protection with a trait behind it.
     * Groups: {@code element}, {@code targets}, {@code control}, {@code grants}.
     */
    static final Pattern ALL_FIELD_QUOTED_PROTECTION_GRANT = Pattern.compile(
        "(?i)^(?<pre>Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+)?" +
        "All\\s+(?:the\\s+)?" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<targets>Forwards?|Characters?)" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+(?:also\\s+)?gains?\\s+(?<grants>[\"'].+[\"'])" +
        "(?<post>\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn)?[.!]?\\s*$"
    );
    /**
     * Matches "Until end of turn, all [the] [element] [Category X] [targets] [you control]
     * gain/lose +N power [and Keywords]."
     * Groups: {@code element}, {@code category}, {@code targets}, {@code cost}, {@code costcmp},
     * {@code control}, {@code verb}, {@code amount}, {@code keywords}.
     */
    static final Pattern UNTIL_EOT_ALL_FIELD_POWER_BOOST_PATTERN = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,?\\s+" +
        "all\\s+(?:the\\s+)?" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?<targets>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?)" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<costcmp>less|more))?)?" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+(?<verb>gains?|loses?)\\s+\\+?(?<amount>\\d+)\\s+[Pp]ower" +
        "(?:\\s+and\\s+(?<keywords>(?:(?:Haste|First\\s+Strike|Brave)(?:,?\\s+(?:and\\s+)?)?)+))?" +
        // A scaled amount is a different effect, read by UNTIL_EOT_ALL_FIELD_POWER_FOR_EVERY: read
        // flat, "lose 5000 power for every 10 cards in your Break Zone" (26-117R Yuna) took 5000 off
        // at any Break Zone size.
        "(?!\\s+for\\s+(?:each|every)\\b)[.!]?"
    );
    /**
     * Matches "until the end of the turn, all the Forwards opponent controls lose N power for every
     * M [cards in your Break Zone | [Element] Characters you control]." — 26-117R Yuna ("for every
     * 10 cards in your Break Zone") and 3-130R Cagnazzo ("for every 2 Water Characters you control").
     * The amount is taken once per whole {@code per}, so a count short of {@code per} changes
     * nothing. Groups: {@code bz} set for the Break Zone count; otherwise {@code element} and
     * {@code kind} filter the controller's field.
     */
    static final Pattern UNTIL_EOT_ALL_FIELD_POWER_FOR_EVERY = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,?\\s+all\\s+(?:the\\s+)?" +
        "(?<targets>Forwards?|Characters?)\\s+" +
        "(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control)\\s+" +
        "(?<verb>gains?|loses?)\\s+\\+?(?<amount>\\d+)\\s+power\\s+" +
        "for\\s+every\\s+(?<per>\\d+)\\s+" +
        "(?:cards\\s+in\\s+your\\s+(?<bz>Break\\s+Zone)|" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<kind>Characters|Forwards|Backups)\\s+you\\s+control)\\s*[.!]?$"
    );
    /**
     * Matches "Until end of turn, all [the] [element] [targets] [you control] gain [Keywords and]
     * +N power for each point of damage you have received." — 23-058C Dark Knight's replacement
     * clause, the mass twin of {@link #FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH_SELF_DMG}.
     *
     * <p>Separate from {@link #UNTIL_EOT_ALL_FIELD_POWER_BOOST_PATTERN} rather than an option on
     * it, and read ahead of it, for the reason that one states about its own family: that pattern
     * ends at the power amount and scans with {@code find()}, so it matched the "+1000 power" here
     * and dropped the multiplier, handing out a flat 1000 however much damage had been taken. It
     * also prints its keywords <em>after</em> the amount, where this wording prints them before.
     * <ul>
     *   <li>Group {@code element}  — optional element filter</li>
     *   <li>Group {@code targets}  — the card kinds boosted</li>
     *   <li>Group {@code control}  — optional side filter</li>
     *   <li>Group {@code keywords} — keywords granted alongside the boost; empty when none</li>
     *   <li>Group {@code perunit}  — per-damage power amount</li>
     * </ul>
     */
    static final Pattern UNTIL_EOT_ALL_FIELD_POWER_PER_SELF_DMG_PATTERN = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,?\\s+" +
        "all\\s+(?:the\\s+)?" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<targets>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?)" +
        "(?:\\s+(?<control>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+gains?\\s+" +
        "(?<keywords>(?:(?:Haste|First\\s+Strike|Brave)(?:\\s*,\\s*|\\s+and\\s+))*)" +
        "\\+?(?<perunit>\\d+)\\s+[Pp]ower\\s+for\\s+each\\s+point\\s+of\\s+damage\\s+you\\s+have\\s+received[.!]?"
    );
    /**
     * Matches "Until end of turn, all [the] [targets1] [you control] gain +N power
     * and all [the] [targets2] [opponent controls] lose N power."
     * Groups: {@code targets1}, {@code control1}, {@code amount1},
     *         {@code targets2}, {@code control2}, {@code amount2}.
     */
    static final Pattern UNTIL_EOT_DUAL_POWER_SHIFT_PATTERN = Pattern.compile(
        "(?i)Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,?\\s+" +
        "all\\s+(?:the\\s+)?" +
        "(?:(?<element1>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<targets1>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?)" +
        "(?:\\s+(?<control1>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+gains?\\s+\\+?(?<amount1>\\d+)\\s+[Pp]ower" +
        "\\s+and\\s+all\\s+(?:the\\s+)?" +
        "(?:(?<element2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<targets2>Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Characters?)" +
        "(?:\\s+(?<control2>(?:your\\s+)?opponent\\s+controls?|you\\s+control))?" +
        "\\s+loses?\\s+\\+?(?<amount2>\\d+)\\s+[Pp]ower[.!]?"
    );


    // =========================================================================================
    // Select a number
    // =========================================================================================
    // ---- "Select 1 number" patterns -------------------------------------------
    /** Matches the "Select 1 number." opening of an ability that lets the active player pick a cost. */
    static final Pattern SELECT_NUMBER_HEADER = Pattern.compile(
        "(?i)^Select\\s+1\\s+number\\.\\s*"
    );
    /** Matches "Your opponent selects 1 number." — appears as a second header in dual-selection abilities. */
    static final Pattern SELECT_NUMBER_OPPONENT_ALSO = Pattern.compile(
        "(?i)^Your\\s+opponent\\s+selects\\s+1\\s+number\\.\\s*"
    );
    /**
     * Inner effect: "All [the] Forwards of that cost cannot attack this turn."
     * Cannot be handled by the general substitution path since "cannot attack" is not
     * a MassAction in {@link GameContext.MassAction}.
     */
    static final Pattern SELECT_NUMBER_INNER_CANNOT_ATTACK = Pattern.compile(
        "(?i)All\\s+(?:the\\s+)?Forwards?\\s+of\\s+that\\s+cost\\s+cannot\\s+attack\\s+this\\s+turn\\.?"
    );
    /**
     * Inner effect for the dual-number case: "Break all Forwards of cost equal to either number."
     * Both P1's and P2's chosen numbers are used as cost filters.
     */
    static final Pattern SELECT_NUMBER_INNER_EITHER_BREAK = Pattern.compile(
        "(?i)Break\\s+all\\s+Forwards?\\s+of\\s+cost\\s+equal\\s+to\\s+either\\s+number\\.?"
    );
    /**
     * Followup used inside {@link #tryParseChooseCharacter}:
     * "Select 1 number and reveal the top card of your deck.
     *  If the revealed card is of the same cost as the selected number, break it."
     * "It" refers to the previously chosen Forward, not the revealed card.
     */
    static final Pattern FOLLOWUP_SELECT_NUMBER_REVEAL_BREAK = Pattern.compile(
        "(?i)Select\\s+1\\s+number\\s+and\\s+reveal\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck\\.\\s+" +
        "If\\s+the\\s+revealed\\s+card\\s+is\\s+of\\s+the\\s+same\\s+cost\\s+as\\s+the\\s+selected\\s+number,\\s+break\\s+it\\.?"
    );
    /**
     * Followup used inside {@link #tryParseChooseCharacter}:
     * "Select a Job. It gains that Job until the end of the turn." or
     * "Name 1 Job. It gains the named Job until the end of the turn."
     * Matched against the full followup (before the dot-split) so both sentences are seen together.
     */
    static final Pattern FOLLOWUP_SELECT_JOB_GRANT = Pattern.compile(
        "(?i)^(?:Select\\s+a|Name\\s+1)\\s+Job[.!]?\\s+" +
        "It\\s+gains?\\s+(?:that|the\\s+named)\\s+Job\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$"
    );

    // =========================================================================================
    // Look at the top of the deck
    // =========================================================================================
    /**
     * Matches "Look at the top card of your deck. You may put it into the Break Zone."
     */
    static final Pattern LOOK_TOP_DECK_OPTIONALLY_BREAK = Pattern.compile(
        "(?i)Look\\s+at\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck[.!]?\\s*" +
        "You\\s+may\\s+put\\s+it\\s+into\\s+the\\s+Break\\s+Zone[.!]?"
    );
    /**
     * Matches "Look at the top card of your deck. You may place the card at the bottom of your deck."
     *
     * <p>28-102R Princess Sarah prints the second sentence as "You may put it at the bottom of your
     * deck", so both verbs and the pronoun object are admitted. The two readings are the same
     * effect — the card either goes to the bottom or stays where it is.
     */
    static final Pattern LOOK_TOP_DECK_BOTTOM_OR_KEEP = Pattern.compile(
        "(?i)Look\\s+at\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck[.!]?\\s*" +
        "You\\s+may\\s+(?:place|put)\\s+(?:the\\s+card|it)\\s+at\\s+the\\s+bottom\\s+of\\s+your\\s+deck[.!]?"
    );
    /**
     * Matches "Look at the top N cards of your deck. Return them to the top of your deck in any order."
     * <ul>
     *   <li>Group {@code count} — number of cards to look at</li>
     * </ul>
     */
    static final Pattern LOOK_TOP_DECK_RETURN_TOP_ORDERED = Pattern.compile(
        "(?i)Look\\s+at\\s+the\\s+top\\s+(?<count>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s*" +
        "Return\\s+them\\s+to\\s+the\\s+top\\s+of\\s+your\\s+deck\\s+in\\s+any\\s+order[.!]?"
    );
    /**
     * Matches "Look at / Reveal the top N cards of your deck. Add 1 card among them to your hand
     * and return the other cards to the bottom of your deck in any order."  Cards that continue
     * past this clause are handled by {@link #ADDED_CARD_EX_BURST_RIDER}.
     * <ul>
     *   <li>Group {@code count} — number of cards to look at / reveal</li>
     *   <li>Group {@code verb}  — which wording was used; "Reveal" makes the cards public</li>
     * </ul>
     */
    static final Pattern LOOK_TOP_DECK_ADD_TO_HAND_REST_BOTTOM = Pattern.compile(
        "(?i)(?<verb>Look\\s+at|Reveal)\\s+the\\s+top\\s+(?<count>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s*" +
        "Add\\s+1\\s+card\\s+among\\s+them\\s+to\\s+your\\s+hand\\s+and\\s+" +
        // "put the other to the bottom" is the same effect as "return the other cards to the bottom
        // … in any order", printed for a two-card look where there is only one leftover and so
        // nothing to order (21-043C Viera). Without this arm Viera fell through to the peek
        // catch-all, which took the opening sentence and dropped the add entirely.
        "(?:return|put)\\s+the\\s+others?\\s+(?:cards?\\s+)?to\\s+the\\s+bottom\\s+of\\s+your\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?"
    );
    /**
     * Matches Lunafreya 23-129H's rider on the clause above: "If the card added to your hand has
     * an EX Burst, you may trigger its EX Burst effect." plus its parenthetical rules note.
     */
    static final Pattern ADDED_CARD_EX_BURST_RIDER = Pattern.compile(
        "(?i)^[\\s.!]*If\\s+the\\s+card\\s+added\\s+to\\s+your\\s+hand\\s+has\\s+an\\s+EX\\s+Burst,\\s*" +
        "you\\s+may\\s+trigger\\s+its\\s+EX\\s+Burst\\s+effect[.!]?" +
        "(?:\\s*\\([^)]*\\))?\\s*$"
    );
    /**
     * "Look at the top N cards of your deck. Put 1 card among them into the Break Zone and return
     * the other cards to the bottom of your deck in any order. If the card put into the Break Zone
     * is a Job X, &lt;effect&gt;." — 30-074C Garland. Anchored end to end; the rider is optional.
     * Groups: {@code count}, {@code job}, {@code eff}.
     */
    static final Pattern LOOK_TOP_DECK_ONE_TO_BREAK_REST_BOTTOM = Pattern.compile(
        "(?i)^Look\\s+at\\s+the\\s+top\\s+(?<count>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]\\s*" +
        "Put\\s+1\\s+card\\s+among\\s+them\\s+into\\s+the\\s+Break\\s+Zone\\s+and\\s+" +
        "return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck\\s+in\\s+any\\s+order[.!]?" +
        "(?:\\s*If\\s+the\\s+card\\s+put\\s+into\\s+the\\s+Break\\s+Zone\\s+is\\s+an?\\s+Job\\s+(?<job>[^,]+?)\\s*,\\s*" +
        "(?<eff>[^.]+?)[.!]?)?\\s*$"
    );
    /**
     * Matches "Look at the top N cards of your deck. Add 1 card among them to your hand,
     * put 1 card into the Break Zone and return the other cards to the bottom of your deck
     * in any order."
     * <ul>
     *   <li>Group {@code count} — number of cards to look at</li>
     * </ul>
     */
    static final Pattern LOOK_TOP_DECK_ADD_TO_HAND_ONE_TO_BREAK_REST_BOTTOM = Pattern.compile(
        "(?i)Look\\s+at\\s+the\\s+top\\s+(?<count>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s*" +
        "Add\\s+1\\s+card\\s+among\\s+them\\s+to\\s+your\\s+hand[,.]?\\s*" +
        "put\\s+1\\s+card\\s+into\\s+the\\s+Break\\s+Zone\\s+and\\s+" +
        "return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck\\s+in\\s+any\\s+order[.!]?"
    );
    /**
     * Matches "Look at the top N cards of your deck. Add 1 card among them to your hand and put 1
     * card at the bottom of your deck, then put the remaining card on top of your deck." —
     * 21-109C Astrologian, the corpus's one printing.
     *
     * <p>The same two picks as {@link #LOOK_TOP_DECK_ADD_TO_HAND_ONE_TO_BREAK_REST_BOTTOM} over
     * different destinations: the second card goes to the bottom rather than the Break Zone, and
     * what is left goes back on <em>top</em> rather than under. Anchored end to end, because the
     * three destinations are one arrangement and reading two of them would put a card somewhere
     * the card never says.
     *
     * Group: {@code count} — how many cards are looked at.
     */
    static final Pattern LOOK_TOP_DECK_ADD_TO_HAND_ONE_TO_BOTTOM_REST_TOP = Pattern.compile(
        "(?i)^\\s*Look\\s+at\\s+the\\s+top\\s+(?<count>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s*" +
        "Add\\s+1\\s+card\\s+among\\s+them\\s+to\\s+your\\s+hand\\s+and\\s+" +
        "put\\s+1\\s+card\\s+at\\s+the\\s+bottom\\s+of\\s+your\\s+deck[,.]?\\s*" +
        "then\\s+put\\s+the\\s+remaining\\s+cards?\\s+on\\s+top\\s+of\\s+your\\s+deck[.!]?\\s*$"
    );
    /**
     * Matches "Look at / Reveal the top N cards of your deck. Add 1 [Element|Category X] card
     * among them to your hand and put the rest of the cards into the Break Zone."
     * <ul>
     *   <li>Group {@code count}    — number of cards to look at / reveal</li>
     *   <li>Group {@code verb}     — which wording was used; "Reveal" makes the cards public</li>
     *   <li>Group {@code element}  — optional element filter on the card added to hand</li>
     *   <li>Group {@code category} — optional category filter on the card added to hand; the two
     *       filters are alternatives, no card in the corpus states both</li>
     * </ul>
     * The category is captured non-greedily and anchored by the "card among them" that follows,
     * so multi-word categories are picked up whole rather than truncated at the first space.
     */
    static final Pattern LOOK_TOP_DECK_ADD_TO_HAND_REST_BREAK = Pattern.compile(
        "(?i)(?<verb>Look\\s+at|Reveal)\\s+the\\s+top\\s+(?<count>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s*" +
        // The count is read rather than fixed at 1: 16-094C Palmer prints "Add 2 cards", and with
        // "1" hardcoded the whole sentence fell through to the peek catch-all, which took the
        // opening clause and dropped the add and the Break Zone half with it.
        "Add\\s+(?<hand>\\d+)\\s+(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+" +
        "|Category\\s+(?<category>.+?)\\s+)?cards?\\s+among\\s+them\\s+to\\s+your\\s+hand[,]?\\s+and\\s+" +
        "put\\s+the\\s+rest\\s+(?:of\\s+the\\s+cards?\\s+)?into\\s+the\\s+Break\\s+Zone[.!]?"
    );
    /**
     * Matches "Look at the top N cards of your deck. Return these to the top and/or bottom of
     * your deck in any order."  Anything the card adds after this clause is picked up separately
     * via {@link #TRAILING_THEN_CLAUSE} (Schultz 27-100R chains a reveal onto it).
     * <ul>
     *   <li>Group {@code count} — number of cards to look at</li>
     * </ul>
     */
    static final Pattern LOOK_TOP_DECK_TOP_OR_BOTTOM = Pattern.compile(
        "(?i)Look\\s+at\\s+the\\s+top\\s+(?<count>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s*" +
        "Return\\s+(?:them|these)\\s+to\\s+the\\s+top\\s+and[/\\s]?(?:or\\s+)?bottom\\s+of\\s+your\\s+deck\\s+in\\s+any\\s+order[.!]?"
    );

    /** "Then, reveal the top card of your deck. If it is a Water card, add it to your hand." (27-100R Schultz) */
    static final Pattern THEN_REVEALS_FOR_HAND = Pattern.compile(
        "(?i)^\\s*Then,\\s+reveal\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck\\.\\s+If\\s+it\\s+is\\s+an?\\s+(?<element>"
        + "Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+card,\\s+add\\s+it\\s+to\\s+your\\s+hand\\b");
    /**
     * Matches the text left over after a primary clause when the card continues with a
     * "Then, [effect]" sentence.  Group {@code rest} is the follow-on effect text, ready to be
     * handed back to {@link #parse}.
     */
    static final Pattern TRAILING_THEN_CLAUSE = Pattern.compile(
        "(?i)^[\\s.!]*Then,?\\s+(?<rest>\\S.*)$", Pattern.DOTALL
    );
    /**
     * Matches "Look at the top N cards of your deck. Put 1 card among them on top of your
     * deck and the other(s) to the bottom of your deck."
     * Strict 1-to-top, rest-to-bottom split.
     * <ul>
     *   <li>Group {@code count} — number of cards to look at</li>
     * </ul>
     */
    static final Pattern LOOK_TOP_DECK_PICK_ONE_TOP_REST_BOTTOM = Pattern.compile(
        "(?i)Look\\s+at\\s+the\\s+top\\s+(?<count>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s*" +
        "Put\\s+1\\s+card\\s+among\\s+them\\s+on\\s+top\\s+of\\s+your\\s+deck\\s+and\\s+" +
        "the\\s+others?\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck[.!]?"
    );
    /**
     * Catch-all: matches a bare "Look at the top [N cards / card] of your deck" with no further
     * action clause — a pure peek, where the card stays on top and the player just sees it.
     * <ul>
     *   <li>Group {@code count} — number of cards, or absent for the singular "top card" form</li>
     * </ul>
     *
     * <p>Anchored end to end, which the javadoc always claimed and the regex never enforced. Under
     * {@code find()} this was the last parser in a long chain and it matched the opening sentence
     * of <em>any</em> look-at-top text, so whatever followed was discarded and the ability resolved
     * as a peek that does nothing. It won eight abilities that way and not one of them was a bare
     * peek: 16-094C Palmer's "Add 2 cards among them to your hand and put the rest into the Break
     * Zone", 21-043C Viera's and 21-109C Astrologian's adds, 16-126R Leo's and 9-077L Rydia's free
     * casts, and 12-095R Keiss' two-deck look all simply did not happen.
     *
     * <p>Declining them reports them unparsed, which is the honest answer — a peek that silently
     * eats a free cast is a bug nobody is looking for. 5-154S Yeul is the one printing that really
     * is a bare peek; its trailing "You can only use this ability once per turn" is a usage
     * restriction rather than an effect, and {@code tryParseLookTopDeckPeek} strips it before
     * matching so the anchor does not reject it.
     */
    static final Pattern LOOK_TOP_DECK_PEEK = Pattern.compile(
        "(?i)^\\s*Look\\s+at\\s+the\\s+top\\s+(?:(?<count>\\d+)\\s+cards?|card)\\s+of\\s+your\\s+deck[.!]?\\s*$"
    );
    /**
     * Matches "Look at the top card of your deck and your opponent's deck. Put them on the top or
     * bottom of the respective decks." — 12-095R Keiss, the corpus's one printing and the only
     * effect that looks at both decks at once.
     *
     * <p>Anchored end to end. "Respective" is the whole sentence: each card goes back to the deck
     * it came from, and a pattern that read only the first half would have the controller
     * rearranging one deck with the other card unaccounted for.
     */
    static final Pattern LOOK_TOP_BOTH_DECKS_TOP_OR_BOTTOM = Pattern.compile(
        "(?i)^\\s*Look\\s+at\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck\\s+and\\s+" +
        "(?:your\\s+)?opponent's\\s+deck[.!]?\\s*" +
        "Put\\s+them\\s+on\\s+the\\s+top\\s+or\\s+bottom\\s+of\\s+the\\s+respective\\s+decks?[.!]?\\s*$"
    );
    /**
     * Matches "Look at the top X cards of your deck. Reveal 1 Summon [of cost X or less | other
     * than &lt;Elements&gt;] among them and cast it without paying the cost. Then, shuffle the
     * other cards and return them to the bottom of your deck."
     *
     * <p>The two restrictions are alternatives, and one of them must be present: 9-077L Rydia's
     * enters-the-field ability names Elements where her action ability names a cost cap
     * ("Reveal 1 Summon other than Light and Dark among them"). With only the cost arm her auto
     * fell through to the peek catch-all, which took the opening sentence and dropped the free
     * cast. Requiring one of the two keeps an unrestricted "Reveal 1 Summon among them" — which
     * no printing spells — from being claimed here with no filter at all.
     *
     * Groups: {@code count} — card count (numeric or {@code X});
     *         {@code cost}  — cost cap (numeric or {@code X}), absent on the Element arm;
     *         {@code exclelem} — the excluded Element list, absent on the cost arm.
     */
    static final Pattern LOOK_TOP_DECK_CAST_SUMMON_FREE_REST_BOTTOM = Pattern.compile(
        "(?i)Look\\s+at\\s+the\\s+top\\s+(?<count>\\d+|X)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Reveal\\s+1\\s+Summon\\s+(?:of\\s+cost\\s+(?<cost>\\d+|X)\\s+or\\s+less" +
            "|other\\s+than\\s+(?<exclelem>(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
            "(?:\\s*(?:,|and|or)\\s*(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*))" +
        "\\s+among\\s+them\\s+" +
        "and\\s+cast\\s+it\\s+without\\s+paying\\s+(?:its|the)\\s+cost[.!]?\\s+" +
        "(?:Then,?\\s+)?shuffle\\s+the\\s+other\\s+cards?\\s+and\\s+return\\s+them\\s+" +
        "to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck[.!]?"
    );
    /**
     * Matches "Look at the top N cards of your deck. Cast 1 card among them without paying the
     * cost and return the other cards to the bottom of your deck in any order." — 16-126R Leo,
     * the corpus's one printing.
     *
     * <p>Its own pattern rather than an arm of the Summon reader above, because all three of its
     * moving parts differ: it casts a <em>card</em> of any type rather than a Summon, it carries
     * no restriction on what may be cast, and its leftovers are ordered by the player rather than
     * shuffled. Folding it in would have meant making the Summon requirement optional, which is
     * the one thing holding that pattern to the printings it was built for.
     *
     * Group: {@code count} — how many cards are looked at.
     */
    static final Pattern LOOK_TOP_DECK_CAST_ANY_FREE_REST_BOTTOM_ORDERED = Pattern.compile(
        "(?i)^\\s*Look\\s+at\\s+the\\s+top\\s+(?<count>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Cast\\s+1\\s+card\\s+among\\s+them\\s+without\\s+paying\\s+(?:its|the)\\s+cost\\s+and\\s+" +
        "return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+(?:your|the)\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?\\s*$"
    );
    /**
     * "Reveal the top card of your deck. Break all Forwards opponent controls with the same cost
     * as the revealed card. Add the revealed card to your hand."
     */
    static final Pattern REVEAL_TOP_BREAK_SAME_COST_ADD_TO_HAND = Pattern.compile(
        "(?i)Reveal\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck[.!]?\\s+" +
        "Break\\s+all\\s+Forwards?\\s+(?:your\\s+)?opponent\\s+controls?\\s+with\\s+the\\s+same\\s+cost\\s+" +
        "as\\s+the\\s+revealed\\s+card[.!]?\\s+" +
        "Add\\s+the\\s+revealed\\s+card\\s+to\\s+your\\s+hand[.!]?"
    );

    // =========================================================================================
    // Select following actions
    // =========================================================================================
    /**
     * 15-129L Ardyn: "Discard your hand. When you do so, your opponent selects 1 more than the
     * number of discarded cards from 3 following actions. Your opponent can select the same action
     * more than once. "a" "b" "c"" — the options arrive quoted on the same line once
     * {@code CardData.SELECT_ACTIONS_JOINER} has joined them.
     *
     * <p>Not a {@link #SELECT_FOLLOWING_ACTIONS} shape: the count is the discard plus {@code plus},
     * read at resolution, and the menu allows repeats, which that pattern's pick-distinct dialog
     * cannot express. Anchored end to end so no part of it runs without the rest.
     */
    static final Pattern DISCARD_HAND_OPP_SELECTS_REPEATABLE_ACTIONS = Pattern.compile(
        "(?i)^discard\\s+your\\s+hand[.!]\\s+When\\s+you\\s+do\\s+so,\\s+your\\s+opponent\\s+selects\\s+" +
        "(?<plus>\\d+)\\s+more\\s+than\\s+the\\s+number\\s+of\\s+discarded\\s+cards\\s+from\\s+" +
        "(?:the\\s+)?(?<total>\\d+)\\s+following\\s+actions?[.!]\\s+" +
        "Your\\s+opponent\\s+can\\s+select\\s+the\\s+same\\s+action\\s+more\\s+than\\s+once[.!]\\s*" +
        "(?<actions>\"[^\"]+\"(?:\\s*\"[^\"]+\")*)\\s*$"
    );
    /**
     * Captures the components of "[if cond,] select [up to] N of the M following actions. "a" "b" ..."
     * so the action-ability parse chain can resolve it as a modal choice.
     *
     * <p>{@code opp} is set when the printing hands the choice to the other player — "your opponent
     * selects 2 of the 4 following actions" (16-037R Babus, 29-080C Chaos). Only the <em>chooser</em>
     * moves: the options themselves are still written from the controller's seat, so a chosen option
     * reading "your opponent discards 2 cards" still discards from the same hand it always did. The
     * verb is inflected for that subject, which is why it is {@code selects?} rather than
     * {@code select} — see {@code CardData.SELECT_ACTIONS_JOINER}, which has to admit the same two
     * spellings a step earlier or the options never reach this pattern at all.
     *
     * <p>How many may be taken comes in two shapes. The printed number is {@code select}; the other
     * is "select up to the same number of the 3 following actions as &lt;countSrc&gt;" (19-045H
     * Sophie), where the number is counted when the ability resolves and {@code select} is absent.
     * {@code total} is the option count either way, and it is a ceiling rather than decoration in
     * the second shape: the options are a menu, each takeable once, so a count above it buys
     * nothing. {@code countSrc} is read by {@link #SELECT_ACTIONS_COUNT_SOURCE_FIELD}.
     *
     * <p>A third spelling prints no option count at all — "select 1 from the following" (2-109H
     * Golbez, and 3-138H Ceodore's choose followup) or "select 1 of the following actions" (3-154S
     * Zidane), where the menu that follows is the total.
     * It lands in {@code selectFrom} rather than {@code select} because Java forbids two groups of
     * one name; {@code ActionResolverChoose.selectActionsPrintedCount} is what reads whichever of
     * the two the text filled, so no caller has to know which spelling it got.
     *
     * <p>{@code notYet} is "… following actions that you have not selected this turn" (30-032L
     * Roca): the menu offers only the options this card has not yet taken this turn.
     */
    static final Pattern SELECT_FOLLOWING_ACTIONS = Pattern.compile(
        "(?i)^(?:if\\s+[^,]+,\\s+)?(?<opp>your\\s+opponent\\s+)?selects?\\s+(?<upTo>up\\s+to\\s+)?"
        + "(?:(?:(?<select>\\d+)\\s+of\\s+the|the\\s+same\\s+number\\s+of\\s+the)\\s+"
        + "(?<total>\\d+)\\s+following\\s+actions?"
        + "(?<notYet>\\s+that\\s+you\\s+have\\s+not\\s+selected\\s+this\\s+turn)?"
        + "|(?<selectFrom>\\d+)\\s+(?:from|of)\\s+the\\s+following(?:\\s+actions?)?)"
        + "(?:\\s+as\\s+(?<countSrc>[^.!]+))?[.!]?\\s*(?<actions>.+)$",
        Pattern.DOTALL
    );
    /**
     * The count source of a "select up to the same number of the N following actions as …" — the
     * board count that decides how many options may be taken. 19-045H Sophie's "the Forwards you
     * control other than Sophie".
     *
     * <p>{@code exclude} is a card name, which is what "other than Sophie" means: the count leaves
     * out every Forward of that name, not merely the one resolving the ability.
     *
     * <p>The counter form is {@link #SELECT_ACTIONS_COUNT_SOURCE_COUNTERS}; a count source matching
     * neither declines the whole ability rather than defaulting to a number the card does not print.
     */
    static final Pattern SELECT_ACTIONS_COUNT_SOURCE_FIELD = Pattern.compile(
        "(?i)^(?:the\\s+)?(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control" +
        "(?:\\s+other\\s+than\\s+(?<exclude>.+?))?$"
    );
    /**
     * The counter form of a "select up to the same number of the N following actions as …" count
     * source — 16-031R Scarlet's "as Development Counters placed on Scarlet", the pile on the card
     * resolving the ability.
     *
     * <p>Groups: {@code counter} — the counter's name; {@code card} — which card's pile, checked
     * against the source.
     */
    static final Pattern SELECT_ACTIONS_COUNT_SOURCE_COUNTERS = Pattern.compile(
        "(?i)^(?:the\\s+)?(?<counter>.+?)\\s+Counters?\\s+placed\\s+on\\s+(?<card>.+?)$"
    );
    /**
     * Extracts the individual quoted action strings from the {@code actions} capture group.
     *
     * <p>Group 2 catches a permanence reminder printed <em>outside</em> the quotation, which the
     * set-12 Monster cycle (12-006C Ogre and its five siblings) uses to mark its first option as
     * outlasting the turn. It belongs to the option it follows, so callers append it: without that
     * the option reads "Ogre also becomes a Forward with 8000 power." with nothing to say whether
     * that is until end of turn or for good, and the two are different cards.
     */
    static final Pattern SELECT_FOLLOWING_QUOTED_ACTION = Pattern.compile(
        "\"([^\"]+)\"" +
        "(?:\\s*(\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\)))?",
        Pattern.CASE_INSENSITIVE
    );
    /**
     * Each count a select menu prints, its own and every upgrade's — "select 1 of the 2 following
     * actions. If you control a Card Name Cecil, select up to 2 of the 2 following actions instead."
     * (17-138S Rosa). Group 1 is set for "up to"; group 2 is the number. Read by
     * {@code ActionResolverChoose.singleOptionMenuOptions}.
     */
    static final Pattern SELECT_COUNT_CLAUSE = Pattern.compile(
        "(?i)\\bselect\\s+(up\\s+to\\s+)?(\\d+)\\b"
    );

    /**
     * "Select [up to] N from the following. "&lt;option&gt;" "&lt;option&gt;" …" as a <em>choose
     * followup</em> — the modal menu whose options all act on the Forward the choose already
     * picked. 3-138H Ceodore, whose three options each start "It gains …".
     *
     * <p>The sibling of {@link #SELECT_FOLLOWING_ACTIONS}, which reads the same menu as a whole
     * ability and re-parses each option through {@code parse}. That cannot answer for this one:
     * the options say "it", and only the choose that ran in front of them knows what "it" is, so
     * they go through {@code parseTargetAction} against the chosen list instead.
     *
     * <p>Anchored end to end. Every branch in the followup chain below it scans with {@code find()},
     * so an unanchored read would let one of them take a verb out of a quoted option and run it
     * with the choice dropped — which is exactly what Ceodore did before this existed, granting
     * +1000 power whatever the player would have picked.
     */
    static final Pattern FOLLOWUP_SELECT_FROM_FOLLOWING = Pattern.compile(
        "(?i)^selects?\\s+(?<upTo>up\\s+to\\s+)?(?<select>\\d+)\\s+(?:from|of)\\s+the\\s+following(?:\\s+actions?)?[.!]?\\s*"
        + "(?<actions>\"[^\"]+\"(?:\\s*(?:\\([^)]*\\)\\s*)?\"[^\"]+\")*\\s*(?:\\([^)]*\\))?)\\s*$",
        Pattern.DOTALL
    );

    /**
     * "[CardName] also becomes a Forward with N power. (This effect does not end at the end of the
     * turn.)" — the permanent twin of {@link #BECOME_FORWARD_UNTIL_EOT_PATTERN}, and the first of
     * the two options the set-12 Monster cycle offers as it enters: 12-006C Ogre, 12-036C Mimic,
     * 12-042C Cactuar, 12-064C Objet d'Art, 12-086C Behemoth and 12-094C Captain.
     *
     * <p>The reminder is required, not optional. It is the only thing separating this from the
     * turn-scoped form, and a Monster that becomes a Forward for good is a permanent change to what
     * the card is — not something to infer from its absence.
     *
     * <p>Anchored end to end, and the name is checked against the printing card by
     * {@link ActionResolverState#tryParseSelfBecomeForwardPermanently}.
     *
     * <p>The set-7 cycle — 7-006R Varuna, 7-026R Gremlin, 7-050R Condor, 7-070R Zaghnal, 7-098R
     * Flanborg and 7-111R Geosgaeno — prints the same promotion with two additions, both optional
     * here. It guards the sentence with "if [Self] is not a Forward," and it extends the reminder
     * with "This ability will not trigger if [Self] is a Forward." Those say the same thing twice:
     * the promotion is a one-way door, and the ability is spent once through it. Either is asked as
     * the ability triggers ({@link ActionResolverState#becomesForwardConditionHolds}), and the board
     * answers again at resolution, when another copy of it on the Stack may have come first.
     *
     * <p>{@code traits} carries the keywords some of the cycle grants alongside the power — Varuna's
     * Brave. {@code grant} is a quoted ability granted with it (Gremlin, Condor, Flanborg), granted
     * only when the promotion happens. It has to be read here: left unmatched, the find()-ing
     * parsers took the quotation out of the middle and ran it as the trigger's effect — Gremlin
     * dulled and froze a Forward on every discard, Condor activated every Wind Character whenever a
     * Backup arrived.
     *
     * <p>{@code ctrl} is Condor's second gate ("if you control 5 or more Backups and if …").
     */
    /**
     * "&lt;reveal the top N … Add 1 X among them to your hand and return the other cards to the bottom
     * of your deck in any order.&gt; If it is a &lt;filter&gt;, also &lt;payoff&gt;." — 18-038C Kytes.
     * Anchored: the payoff's own find()-ing parser claimed the whole text and ran it ungated,
     * dropping the reveal. Groups: {@code reveal}, {@code elem}, {@code cat}, {@code type},
     * {@code payoff}.
     */
    /**
     * "reveal the top N cards of your deck. Add all the &lt;filter&gt; [and &lt;filter&gt;] among them to
     * your hand and put the rest of the cards into the Break Zone." — 29-095H Ramuh (XVI). Anchored.
     * Groups: {@code n}, {@code filters}.
     */
    static final Pattern REVEAL_TOP_ADD_ALL_MATCHING_REST_BZ = Pattern.compile(
        "(?i)^reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards?\\s+of\\s+your\\s+deck[.!]\\s+Add\\s+all\\s+(?:the\\s+)?" +
        "(?<filters>.+?)\\s+among\\s+them\\s+to\\s+your\\s+hand\\s+and\\s+put\\s+the\\s+rest\\s+of\\s+the\\s+cards\\s+" +
        "into\\s+the\\s+Break\\s+Zone[.!]?\\s*$"
    );
    /**
     * "discard 1 &lt;type&gt; or &lt;type&gt;" — an alternation of types and/or Jobs, 29-095H Ramuh's
     * "1 Summon or Job Eikon". Anchored; at least one "or". Group {@code type}.
     */
    static final Pattern DISCARD_TYPE_ALTERNATION = Pattern.compile(
        "(?i)^discard\\s+1\\s+(?<type>(?:Summon|Forward|Backup|Monster|Character|Job\\s+[^.]+?)" +
        "(?:\\s+or\\s+(?:Summon|Forward|Backup|Monster|Character|Job\\s+[^.]+?))+)[.!]?\\s*$"
    );
    static final Pattern REVEAL_ADD_THEN_IF_ADDED_IS_ALSO = Pattern.compile(
        "(?is)^(?<reveal>reveal\\s+the\\s+top\\s+\\d+\\s+cards?\\s+of\\s+your\\s+deck[.!]\\s+Add\\s+.+?\\s+among\\s+" +
        "them\\s+to\\s+your\\s+hand\\s+and\\s+return\\s+the\\s+other\\s+cards\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+" +
        "deck\\s+in\\s+any\\s+order[.!])\\s+If\\s+it\\s+is\\s+an?\\s+" +
        "(?:(?<elem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?(?:Category\\s+(?<cat>\\S+)\\s+)?" +
        "(?<type>Character|Forward|Backup|Monster|Summon|card),\\s+also\\s+(?<payoff>[^.]+)[.!]?\\s*$"
    );
    static final Pattern SELF_BECOME_FORWARD_PERMANENT = Pattern.compile(
        "(?i)^\\s*(?:if\\s+(?<ctrl>you\\s+control\\s+[^.,]+?)\\s+and\\s+)?" +
        "(?:if\\s+(?<guard>[^.,]+?)\\s+is\\s+not\\s+a\\s+Forward,\\s+)?" +
        "(?<name>[^.,]+?)\\s+also\\s+becomes?\\s+a\\s+Forward\\s+with\\s+(?<power>\\d+)\\s+power" +
        "(?<traits>(?:\\s+and\\s+(?:Haste|First\\s+Strike|Brave))+)?" +
        "(?:\\s+and\\s+\"(?<grant>[^\"]+)\")?[.!]?\\s*" +
        "\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?" +
        "(?:\\s*This\\s+ability\\s+will\\s+not\\s+trigger\\s+if\\s+[^.]+?\\s+is\\s+a\\s+Forward\\.?)?\\)" +
        // Opus 30 prints the guard after the reminder rather than inside it: 30-048R Malebranche,
        // 30-119S Yeti.
        "(?:\\s*This\\s+ability\\s+will\\s+not\\s+trigger\\s+if\\s+[^.]+?\\s+is\\s+a\\s+Forward\\.?)?\\s*$"
    );
    /**
     * "This ability will not trigger if [Self] is a Forward" — group {@code name}. The reminder of the
     * set-7 cycle, which says "if [Self] is not a Forward" too, and the only word of it on 30-048R
     * Malebranche and 30-119S Yeti.
     */
    static final Pattern NO_TRIGGER_WHILE_A_FORWARD = Pattern.compile(
        "(?i)\\bThis\\s+ability\\s+will\\s+not\\s+trigger\\s+if\\s+(?<name>[^.]+?)\\s+is\\s+a\\s+Forward\\b"
    );

    /**
     * "Your opponent reveals the top card of their deck. If the revealed card's cost is N or less,
     * deal it D1 damage. If the revealed card's cost is M or more, deal it D2 damage." — the payoff
     * of 12-042C Cactuar's second option, and the corpus's only reveal of the <em>opponent's</em>
     * top card that reads its cost.
     *
     * <p>Read as one followup rather than three sentences because the reveal produces nothing but
     * the number the two branches spend, and neither branch means anything without it. Split, the
     * last sentence alone matched the plain damage followup and Cactuar dealt a flat 10000
     * unconditionally — the worst kind of wrong, since it looked like it worked.
     *
     * <p>Groups: {@code lowCost}/{@code lowDamage} for the "or less" arm, {@code highCost}/
     * {@code highDamage} for the "or more" arm. The two thresholds are captured separately rather
     * than assumed adjacent: nothing in the wording makes them so, and a printing that left a gap
     * would deal nothing in it, which is what the text would then say.
     */
    static final Pattern FOLLOWUP_OPP_REVEAL_TOP_COST_BRANCH_DAMAGE = Pattern.compile(
        "(?i)Your\\s+opponent\\s+reveals\\s+the\\s+top\\s+card\\s+of\\s+(?:their|his/her)\\s+deck[.!]?\\s+" +
        "If\\s+the\\s+revealed\\s+card'?s\\s+cost\\s+is\\s+(?<lowCost>\\d+)\\s+or\\s+less,\\s+" +
        "deal\\s+it\\s+(?<lowDamage>\\d+)\\s+damage[.!]?\\s+" +
        "If\\s+the\\s+revealed\\s+card'?s\\s+cost\\s+is\\s+(?<highCost>\\d+)\\s+or\\s+more,\\s+" +
        "deal\\s+it\\s+(?<highDamage>\\d+)\\s+damage[.!]?"
    );
    /**
     * The surcharge rider on a modal choice: "If you selected N actions, the cost required to cast
     * [Self] is increased by 《C》《C》." — Bahamut SIN 28-087H, the only card that prices its
     * options rather than fixing how many of them you get.
     *
     * <p>Read from both sides of the cast. {@code CardData.extraCost()} turns it into the optional
     * payment the play menu offers, and the modal parser turns it back into how many actions the
     * player may then take — one pattern, so the price on the menu and the count at resolution
     * cannot come apart.
     *
     * <p>Groups: {@code actions} — how many options the surcharge buys; {@code name} — the card
     * being cast, checked against the source's own name by the caller; {@code cost} — the raw cost
     * tokens, currently always Crystals.
     */
    static final Pattern SELECT_FOLLOWING_ACTIONS_COST_INCREASE = Pattern.compile(
        "(?i)If\\s+you\\s+selected\\s+(?<actions>\\d+)\\s+actions?,\\s+the\\s+cost\\s+required\\s+to\\s+cast\\s+"
        + "(?<name>[^.]+?)\\s+is\\s+increased\\s+by\\s+(?<cost>(?:《[^》]*》)+)[.!]?");
    /**
     * Matches an inline conditional upgrade sentence that may appear before the quoted actions:
     * "If you control N or more [Element] [Type], select [up to] M of the K following actions instead."
     * Groups: {@code condCount}, {@code condElement} (optional), {@code condType},
     *         {@code condUpTo} (optional), {@code condSelect}.
     */
    static final Pattern SELECT_FOLLOWING_ACTIONS_CONDITIONAL_UPGRADE = Pattern.compile(
        "(?i)^If\\s+you\\s+control\\s+(?<condCount>\\d+)\\s+or\\s+more\\s+" +
        "(?:(?<condElement>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<condType>Forwards?|Backups?|Monsters?|Characters?|Summons?),\\s+" +
        "select\\s+(?<condUpTo>up\\s+to\\s+)?(?<condSelect>\\d+)\\s+of\\s+the\\s+\\d+\\s+" +
        "following\\s+actions?\\s+instead[.!]?\\s*",
        Pattern.DOTALL
    );
    /**
     * Matches an inline conditional upgrade gated on the damage the ability's own controller has
     * taken, appearing before the quoted actions: "If you have received N points of damage[ or
     * more], select [up to] M of the K following actions instead."
     *
     * <p>The largest of the three upgrade families — Celes 11-118L, Aldore Emperor 13-122H,
     * Yuna 16-134S, Sol (FFBE) 18-106H, Snovlinka 27-112H, Ultimecia 7-133S, Dark Fina 8-042L and
     * Meia 9-095L.
     *
     * <p>"or more" is optional and changes nothing: Ultimecia prints "If you have received 6
     * points of damage" and means at least six, the way every damage threshold in the game does.
     *
     * <p>Groups: {@code dmgCount}, {@code dmgUpTo} (optional), {@code dmgSelect}.
     */
    /**
     * Any other game-state upgrade: "If &lt;condition&gt;, select [up to] M of the K following
     * actions instead." — 17-138S Rosa's "If you control a Card Name Cecil". Read after the
     * specific upgrades above; the condition goes through {@code parseDamageInsteadCondition}.
     * Groups: {@code cond}, {@code stUpTo}, {@code stSelect}.
     */
    static final Pattern SELECT_FOLLOWING_ACTIONS_STATE_UPGRADE = Pattern.compile(
        "(?i)^If\\s+(?<cond>[^,]+),\\s+" +
        "select\\s+(?<stUpTo>up\\s+to\\s+)?(?<stSelect>\\d+)\\s+of\\s+the\\s+\\d+\\s+" +
        "following\\s+actions?\\s+instead[.!]?\\s*",
        Pattern.DOTALL
    );
    static final Pattern SELECT_FOLLOWING_ACTIONS_DAMAGE_UPGRADE = Pattern.compile(
        "(?i)^If\\s+you\\s+have\\s+received\\s+(?<dmgCount>\\d+)\\s+points?\\s+of\\s+damage" +
        "(?:\\s+or\\s+more)?,\\s+" +
        "select\\s+(?<dmgUpTo>up\\s+to\\s+)?(?<dmgSelect>\\d+)\\s+of\\s+the\\s+\\d+\\s+" +
        "following\\s+actions?\\s+instead[.!]?\\s*",
        Pattern.DOTALL
    );
    /**
     * Matches an inline conditional upgrade gated on the opponent's hand size, appearing before the
     * quoted actions: "If your opponent has [no|N cards or less] cards in their hand, select [up to]
     * M of the K following actions instead." (e.g. Physalis' empty-hand upgrade to select up to 2).
     * Groups: {@code handCount} (absent means "no cards" = 0), {@code handUpTo} (optional),
     *         {@code handSelect}.
     */
    static final Pattern SELECT_FOLLOWING_ACTIONS_HAND_UPGRADE = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+has\\s+" +
        "(?:no\\s+cards?|(?<handCount>\\d+)\\s+cards?\\s+or\\s+less)\\s+in\\s+" +
        "(?:his/her|his|her|their)\\s+hand,\\s+" +
        "select\\s+(?<handUpTo>up\\s+to\\s+)?(?<handSelect>\\d+)\\s+of\\s+the\\s+\\d+\\s+" +
        "following\\s+actions?\\s+instead[.!]?\\s*",
        Pattern.DOTALL
    );

    // =========================================================================================
    // Counters
    // =========================================================================================
    /**
     * Matches "Place N [Name] Counter(s) on [CardName][.]".
     * <ul>
     *   <li>Group {@code count} — number of counters to place</li>
     *   <li>Group {@code name}  — counter name (e.g. {@code "Shuriken"})</li>
     *   <li>Group {@code target} — card name the counters are placed on</li>
     * </ul>
     */
    /**
     * Matches "Place N [Name] Counter(s) on each Job [X] you control." — the end-of-turn tick that
     * grows 15-011L Palom and 15-119L Porom, and every other Apprentice Mage beside them.
     *
     * <p>Must precede {@link #PLACE_COUNTERS}, which is read with find() and would take
     * "each Job Apprentice Mage you control" as a card name. That parser's own source-name check
     * is all that stops it today, so this one is anchored at both ends and goes first.
     *
     * <p>Groups: {@code count}, {@code name} (the counter), {@code job}.
     */
    /**
     * Matches "If [Self] used [SpecialA] and [SpecialB] this turn, [effect]" — 7-059L Bartz's Rapid
     * Fire, which pays off only after both of his other Special abilities have been used.
     *
     * <p>The corpus's only ability that reads back <em>which named Special abilities</em> a card has
     * used, so the tracking behind it is deliberately minimal: a per-turn record of Special names
     * keyed by card, written where an activation's costs are paid.
     *
     * <p>Both names are captured lazily and separated on the last " and " before "this turn", which
     * is safe while the shape stays two names; a third would need a list form here and in the
     * handler.
     *
     * <p>Groups: {@code name} — the card, checked against the source; {@code first} and
     * {@code second} — the Special ability names; {@code effect} — what happens if both were used.
     */
    static final Pattern IF_SOURCE_USED_SPECIALS_THIS_TURN = Pattern.compile(
        "(?i)^If\\s+(?<name>[A-Z][A-Za-z''\\-\\s()]+?)\\s+used\\s+(?<first>.+?)\\s+and\\s+(?<second>.+?)\\s+" +
        "this\\s+turn,\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    static final Pattern PLACE_COUNTERS_ON_EACH_JOB = Pattern.compile(
        "(?i)^Place\\s+(?<count>\\d+)\\s+(?<name>.+?)\\s+Counters?\\s+on\\s+each\\s+Job\\s+" +
        "(?<job>.+?)\\s+you\\s+control[.!]?$"
    );
    static final Pattern PLACE_COUNTERS = Pattern.compile(
        "(?i)Place\\s+(?<count>\\d+)\\s+(?<name>.+?)\\s+Counters?\\s+on\\s+(?<target>[^.!,]+)\\s*[.!]?"
    );
    /**
     * Matches "Remove all [Name] Counters from [CardName][.]".
     * <ul>
     *   <li>Group {@code name}   — counter name (e.g. {@code "Fortune"})</li>
     *   <li>Group {@code target} — card name the counters are removed from</li>
     * </ul>
     */
    static final Pattern REMOVE_ALL_COUNTERS = Pattern.compile(
        "(?i)Remove\\s+all\\s+(?<name>.+?)\\s+Counters?\\s+from\\s+(?<target>[^.!,]+)\\s*[.!]?"
    );
    /**
     * Matches "Place N [Name] Counter(s) on [CardName] for each [Element] [Category X] [Job Y]
     * [Type] you control." — 12-109L Lenna, who counts Backups, and 13-067L Leo, who counts
     * Category FFCC Characters.
     *
     * <p>The multiplier clause is the same one {@link #REMOVE_WARP_COUNTERS_FROM_NAMED} below
     * already reads, and is spelled the same way here on purpose: the two sentences scale by the
     * identical board question and differ only in which direction the counters move. This one had
     * only the bare type, so Leo's "Category FFCC" met no slot, the required "for each" separator
     * never lined up again, and the whole sentence went unread — the counters his action ability
     * spends were never placed.
     *
     * <p>Groups: {@code count}, {@code name}, {@code target}, and the multiplier's optional
     * {@code element}, {@code category} and {@code job} alongside the required {@code type}.
     */
    static final Pattern PLACE_COUNTERS_FOR_EACH = Pattern.compile(
        "(?i)^[Pp]lace\\s+(?<count>\\d+)\\s+(?<name>.+?)\\s+Counters?\\s+on\\s+(?<target>.+?)" +
        "\\s+for\\s+each\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?:Job\\s+(?<job>.+?)\\s+)?" +
        "(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control[.!]?$"
    );
    /**
     * Matches "Remove N Warp Counter(s) from [CardName][ for each [Element] [Category X]
     * [Job Y] [Type] you control]." — 21-007L Shadow, 23-050H Noel.
     *
     * <p>Both ends are anchored, and deliberately so. Unanchored at the front it would claim
     * 29-086H Shadow's "you may remove 2 Warp Counters from Shadow. If you do so, …", dropping the
     * cost prompt and the clause it pays for; unanchored at the back it would swallow the
     * "This effect will trigger only if …" restriction that {@code CardData} leaves in the effect
     * text of some of these cards, silently discarding a trigger condition.
     *
     * <p>Groups: {@code count}, {@code name}, and the optional multiplier's {@code element},
     * {@code category}, {@code job} and {@code type}. Without the "for each" clause the count is
     * flat, which is the far more common printing.
     */
    /**
     * 29-086H Shadow: "you may remove N Warp Counters from [Self]. If you do so, you cannot cast any
     * cards during this turn and you skip Attack Phase in this turn."
     *
     * <p>Its own pattern rather than an arm of {@link #REMOVE_WARP_COUNTERS_FROM_NAMED}, whose
     * anchoring exists to keep exactly this sentence out: the removal is optional and the second
     * sentence is its price, so reading the removal alone would hand the counters over for free.
     * Groups: {@code count}, {@code name}.
     */
    static final Pattern MAY_REMOVE_WARP_COUNTERS_THEN_NO_CAST_NO_ATTACK = Pattern.compile(
        "(?i)^you\\s+may\\s+remove\\s+(?<count>\\d+)\\s+Warp\\s+Counters?\\s+from\\s+(?<name>[^.,]+?)[.!]\\s*" +
        "If\\s+you\\s+do\\s+so,\\s*you\\s+cannot\\s+cast\\s+any\\s+cards\\s+(?:during|in)\\s+this\\s+turn\\s+and\\s+" +
        "you\\s+skip\\s+(?:the\\s+)?Attack\\s+Phase\\s+(?:in|during)\\s+this\\s+turn[.!]?$"
    );
    static final Pattern REMOVE_WARP_COUNTERS_FROM_NAMED = Pattern.compile(
        "(?i)^Remove\\s+(?<count>\\d+)\\s+Warp\\s+Counters?\\s+from\\s+(?<name>[^.,]+?)" +
        "(?:\\s+for\\s+each\\s+" +
            "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
            "(?:Category\\s+(?<category>\\S+)\\s+)?" +
            "(?:Job\\s+(?<job>.+?)\\s+)?" +
            "(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control" +
        ")?[.!]?$"
    );
    /**
     * Matches "If N or more Warp Counters are placed on [CardName], [effect]" — the resolution-time
     * gate on 21-007L Shadow's end-of-turn ability.
     *
     * <p>Warp Counters only, not counters in general. They are the one kind that does not live in
     * the counter map (see {@link GameContext#warpCountersOnNamed}), so the gate needs its own
     * lookup; the other four cards in the corpus printing this sentence shape count Weapon, EXP,
     * Reraise and Barrier Counters, and each is already claimed by a parser of its own.
     */
    static final Pattern WARP_COUNTER_COUNT_GATE = Pattern.compile(
        "(?i)^If\\s+(?<count>\\d+)\\s+or\\s+more\\s+Warp\\s+Counters?\\s+are\\s+placed\\s+on\\s+" +
        "(?<card>[^,]+?),\\s*(?<effect>.+)$",
        Pattern.DOTALL
    );

    // =========================================================================================
    // Choices scaled by a board count
    // =========================================================================================
    /**
     * Matches "Choose 1 Forward opponent controls. [Name] gains its Special Ability until the end of the turn.
     * You can use this ability without paying any cost but only once."
     * Group {@code sourceName} — card name that gains the ability (used for logging).
     */
    static final Pattern CHOOSE_OPP_FWD_GAINS_SPECIAL_ABILITY_FREE_ONCE = Pattern.compile(
        "(?i)^Choose\\s+1\\s+Forward\\s+(?:your\\s+)?opponent\\s+controls[,.]?\\s+" +
        "(?<sourceName>.+?)\\s+gains\\s+its\\s+Special\\s+Abilit(?:y|ies)\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?\\s+" +
        "You\\s+can\\s+use\\s+this\\s+ability\\s+without\\s+paying\\s+any\\s+cost\\s+but\\s+only\\s+once[.!]?\\s*$"
    );
    /**
     * "Forward opponent controls which has been dealt damage this turn" (3-133C Quina), the long way
     * to say "damaged Forward opponent controls". Group {@code who} is the words between.
     */
    static final Pattern FORWARD_DEALT_DAMAGE_THIS_TURN = Pattern.compile(
        "(?i)Forward\\s+(?<who>(?:your\\s+)?opponent\\s+controls)\\s+which\\s+has\\s+been\\s+dealt\\s+damage\\s+this\\s+turn"
    );
    /**
     * Matches "Choose 1 Forward opponent controls which has been dealt damage this turn.
     * If that Forward has a special ability or an action ability, break it."
     */
    static final Pattern CHOOSE_OPP_DAMAGED_FWD_IF_HAS_ABILITY_BREAK = Pattern.compile(
        "(?i)^Choose\\s+1\\s+Forward\\s+(?:your\\s+)?opponent\\s+controls\\s+" +
        "which\\s+has\\s+been\\s+dealt\\s+damage\\s+this\\s+turn[,.]?\\s+" +
        "If\\s+that\\s+Forward\\s+has\\s+(?:a\\s+special\\s+ability|an?\\s+action\\s+ability)" +
        "(?:\\s+or\\s+(?:a\\s+special\\s+ability|an?\\s+action\\s+ability))*,?\\s+break\\s+it[.!]?\\s*$"
    );
    /**
     * Matches "Choose as many &lt;Type&gt; [opponent controls] as [the] &lt;CountSource&gt; you control. &lt;Followup&gt;"
     * where the count is derived at resolution time from the acting player's field.
     * Group {@code targetType} — card type to choose (Forward/Character/etc.).
     * Group {@code targetSide} — "opponent controls" if targeting the opponent's cards; null = self.
     * Group {@code countSrc} — job-bracket, "Category X Type", "Job X", or plain card-type count source.
     * Group {@code countElement} — optional Element filter on the count source ("the Ice Backups
     * you control", 22-024L Kurasame); null = count every Element. Only meaningful in front of a
     * plain card-type {@code countSrc}, which is the only shape the printed corpus qualifies.
     * Group {@code followup} — effect to apply (Dull/Activate/Freeze/Dull-and-Freeze).
     */
    static final Pattern CHOOSE_AS_MANY_AS_FIELD_COUNT = Pattern.compile(
        "(?i)^Choose\\s+(?:as\\s+many|up\\s+to\\s+the\\s+same\\s+number\\s+of)\\s+" +
        "(?<targetType>Forwards?|Characters?|Backups?|Monsters?)(?:\\s+Cards?)?\\s+" +
        "(?:(?<targetSide>(?:your\\s+)?opponent\\s+controls|you\\s+control)\\s+)?" +
        "as\\s+(?:the\\s+)?" +
        "(?:(?<countElement>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<countSrc>\\[Job\\s*\\([^)]+\\)\\]|Category\\s+\\S+(?:\\s+(?:Forwards?|Characters?|Backups?|Monsters?))?|Job\\s+.+?(?=\\s+you\\s+control)|Forwards?|Backups?|Monsters?|Characters?)" +
        "\\s+you\\s+control[,.]?\\s+" +
        "(?<followup>.+)$"
    );
    /**
     * Matches "Choose up to the same number of Characters as the Job X in your Break Zone
     * and/or Job X you own removed from the game. [Dull/Activate/Freeze] them." (Jill 26-034L).
     * The count is computed at resolution time as (Job X in own Break Zone) + (Job X the acting
     * player owns removed from the game). Group {@code targetType}, {@code job}, {@code followup}.
     */
    static final Pattern CHOOSE_AS_MANY_AS_BZ_RFG_JOB = Pattern.compile(
        "(?i)^Choose\\s+(?:as\\s+many|up\\s+to\\s+the\\s+same\\s+number\\s+of)\\s+" +
        "(?<targetType>Forwards?|Characters?|Backups?|Monsters?)(?:\\s+Cards?)?\\s+" +
        "as\\s+(?:the\\s+)?Job\\s+(?<job>.+?)\\s+in\\s+your\\s+Break\\s+Zone\\s+and/or\\s+" +
        "Job\\s+.+?\\s+you\\s+own\\s+removed\\s+from\\s+the\\s+game[,.]?\\s+" +
        "(?<followup>.+)$"
    );
    /**
     * Matches "Choose up to the same number of &lt;Type&gt; [opponent controls] as the
     * &lt;CountType&gt; put in the Break Zone from your field during this turn. &lt;Followup&gt;" —
     * 18-110H Xande, the third count source in this family after
     * {@link #CHOOSE_AS_MANY_AS_FIELD_COUNT}'s board count and {@link #CHOOSE_AS_MANY_AS_BZ_RFG_JOB}'s
     * Break Zone one. This one counts what happened during the turn, so it is answered from
     * {@link GameContext#countSelfPutFromFieldToBzThisTurn} rather than from any zone.
     *
     * <p>Two printings: 18-110H Xande counts every Character, 19-010H Sabin narrows to "Category VI
     * Characters". The optional {@code countCategory} is the whole of the difference — an absent one
     * is the unnarrowed count, not a filter that failed to read.
     *
     * <p>Groups: {@code targetType} — what to choose; {@code targetSide} — whose, null for either;
     * {@code countCategory} — the Category counted, or null for any; {@code countType} — the type
     * being counted; {@code followup} — what is done to the picks.
     */
    static final Pattern CHOOSE_AS_MANY_AS_PUT_TO_BZ_THIS_TURN = Pattern.compile(
        "(?i)^Choose\\s+(?:as\\s+many|up\\s+to\\s+the\\s+same\\s+number\\s+of)\\s+" +
        "(?<targetType>Forwards?|Characters?|Backups?|Monsters?)(?:\\s+Cards?)?\\s+" +
        "(?:(?<targetSide>(?:your\\s+)?opponent\\s+controls|you\\s+control)\\s+)?" +
        "as\\s+(?:the\\s+)?(?:Category\\s+(?<countCategory>\\S+)\\s+)?" +
        "(?<countType>Forwards?|Characters?|Backups?|Monsters?)\\s+" +
        "put\\s+in(?:to)?\\s+the\\s+Break\\s+Zone\\s+from\\s+your\\s+field\\s+during\\s+this\\s+turn[,.]?\\s+" +
        "(?<followup>.+)$"
    );
    /**
     * Matches "Choose up to the same number of Characters as the [Name] Counters placed on [card]. Activate them."
     * At resolution time {@code xValue} holds the counter count captured before the card was put into the Break Zone.
     * Group {@code counterName} — counter type (e.g. "Monster"); group {@code card} — source card name.
     */
    static final Pattern CHOOSE_COUNTER_SCALE_CHARS_ACTIVATE = Pattern.compile(
        "(?i)Choose\\s+up\\s+to\\s+the\\s+same\\s+number\\s+of\\s+Characters?\\s+as\\s+the\\s+(?<counterName>.+?)\\s+Counters?\\s+placed\\s+on\\s+(?<card>.+?)[,.]\\s*Activate\\s+them[.!]?"
    );
    /**
     * Matches "Look at the same number of cards from the top of your deck as the [Name] Counters placed on [card].
     * Add 1 card among them to your hand. Then, shuffle the other cards and return them to the bottom of your deck."
     * At resolution time {@code xValue} holds the counter count captured before the card was put into the Break Zone.
     * Group {@code counterName} — counter type (e.g. "Monster"); group {@code card} — source card name.
     */
    static final Pattern LOOK_COUNTER_SCALE_ADD_TO_HAND_REST_BOTTOM = Pattern.compile(
        "(?i)Look\\s+at\\s+the\\s+same\\s+number\\s+of\\s+cards?\\s+from\\s+the\\s+top\\s+of\\s+your\\s+deck\\s+as\\s+the\\s+(?<counterName>.+?)\\s+Counters?\\s+placed\\s+on\\s+(?<card>.+?)[,.]" +
        ".+?Add\\s+1\\s+card.+?to\\s+your\\s+hand.+?(?:shuffle|return).+?bottom.+?deck[.!]?"
    );
    /**
     * Matches "Look at / Reveal the same number of cards from the top of your deck as the
     * [Element] [Type] you control. Add 1 card among them to your hand and return the other cards
     * to the bottom of your deck in any order." -- 27-053C Lehko Habhoka.
     *
     * <p>The board-scaled sibling of {@link #LOOK_TOP_DECK_ADD_TO_HAND_REST_BOTTOM}, whose count is
     * a literal, and of {@link #LOOK_COUNTER_SCALE_ADD_TO_HAND_REST_BOTTOM}, whose count comes off
     * a counter pile. This one is only known at resolution, so the parser reads the field then
     * rather than when the text is parsed.
     * <ul>
     *   <li>Group {@code verb}    -- "Look at" or "Reveal"; the latter makes the cards public</li>
     *   <li>Group {@code element} -- optional Element filter on what is counted; absent = any</li>
     *   <li>Group {@code type}    -- the card type counted, e.g. "Backups"</li>
     * </ul>
     */
    static final Pattern LOOK_SELF_FIELD_SCALE_ADD_TO_HAND_REST_BOTTOM = Pattern.compile(
        "(?i)(?<verb>Look\\s+at|Reveal)\\s+the\\s+same\\s+number\\s+of\\s+cards?\\s+from\\s+the\\s+top\\s+" +
        "of\\s+your\\s+deck\\s+as\\s+the\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control[.!]?\\s*" +
        "Add\\s+1\\s+card\\s+among\\s+them\\s+to\\s+your\\s+hand\\s+and\\s+" +
        "return\\s+the\\s+other\\s+cards?\\s+to\\s+the\\s+bottom\\s+of\\s+your\\s+deck\\s+in\\s+any\\s+order[.!]?"
    );

    // =========================================================================================
    // Crystals; hand to the bottom of the deck
    // =========================================================================================
    /** Matches "Gain 《C》[《C》...]." — captures one or more consecutive Crystal symbols. */
    static final Pattern GAIN_CRYSTAL = Pattern.compile(
        "(?i)Gain\\s+(?<crystals>(?:《C》)+)[.!]?"
    );
    /** Matches "Gain 《C》 for each CP paid as X." — crystal count equals the X value paid. */
    static final Pattern GAIN_CRYSTAL_PER_X = Pattern.compile(
        "(?i)Gain\\s+《C》\\s+for\\s+each\\s+CP\\s+paid\\s+as\\s+X[.!]?"
    );
    /**
     * Matches "If your opponent has a 《C》, [also] gain 《C》." — 24-077H The Emperor's second
     * sentence, read on its own. Grants 1 Crystal only when the opponent currently holds at least
     * one Crystal. Read with matches(), so it claims only the whole sentence.
     */
    static final Pattern GAIN_CRYSTAL_IF_OPPONENT_HAS = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+has\\s+a\\s+《C》,\\s+(?:also\\s+)?gain\\s+《C》[.!]?$"
    );
    /**
     * Matches "Draw N card(s), then place M card(s) from your hand at the bottom of your deck."
     * Group 1 = draw count, Group 2 = place count.
     */
    /**
     * 10-125H Leviathan: "Draw N cards, then put M card(s) from your hand on the top or bottom of
     * your deck." The top-or-bottom sibling of {@link #DRAW_THEN_PLACE_HAND_TO_BOTTOM}; anchored end
     * to end.
     */
    static final Pattern DRAW_THEN_PUT_HAND_ON_TOP_OR_BOTTOM = Pattern.compile(
        "(?i)^Draw\\s+(?<draw>\\d+)\\s+cards?[,.]?\\s+then\\s+put\\s+(?<put>\\d+)\\s+cards?\\s+from\\s+your\\s+hand\\s+" +
        "on\\s+the\\s+top\\s+or\\s+bottom\\s+of\\s+your\\s+deck\\.?\\s*$"
    );
    static final Pattern DRAW_THEN_PLACE_HAND_TO_BOTTOM = Pattern.compile(
        "(?i)Draw\\s+(\\d+)\\s+cards?[,.]?\\s+then\\s+place\\s+(\\d+)\\s+cards?\\s+from\\s+your\\s+hand\\s+at\\s+the\\s+bottom\\s+of\\s+your\\s+deck[.!]?"
    );
    /**
     * Matches "place [up to N | any number of] cards from your hand at the bottom of your deck
     * [in any order]. Then, draw the same number of cards [as were returned to your deck]." —
     * 8-047C Waltrill, who caps it at 2, and 3-122C Artemicion, who does not cap it at all. The
     * redraw is sized by how many cards the player actually returned, which may be none.
     *
     * <p>Two printings, two spellings of each half, and the halves vary independently: Waltrill
     * writes the cap and the long redraw clause, Artemicion writes neither. Both are admitted
     * rather than given separate patterns because it is one effect — return some of your hand,
     * refill by that many — and the count is the only thing that differs.
     *
     * <p>Group {@code max} carries the cap and is null on the uncapped form, where {@code any} is
     * non-null instead; the parser reads "any number" as a cap of {@link Integer#MAX_VALUE},
     * which both sides of {@code placeUpToFromHandToBottomOfDeck} already clamp to the hand size.
     */
    static final Pattern PLACE_UP_TO_HAND_TO_BOTTOM_THEN_REDRAW = Pattern.compile(
        "(?i)place\\s+(?:up\\s+to\\s+(?<max>\\d+)|(?<any>any\\s+number\\s+of))\\s+cards?\\s+" +
        "from\\s+your\\s+hand\\s+at\\s+the\\s+bottom\\s+" +
        "of\\s+your\\s+deck(?:\\s+in\\s+any\\s+order)?[.,]?\\s+Then[,.]?\\s+draw\\s+the\\s+same\\s+number\\s+" +
        "of\\s+cards?(?:\\s+as\\s+(?:were|was)\\s+returned\\s+to\\s+your\\s+deck)?[.!]?"
    );

    // =========================================================================================
    // Optional payments and "when you do so"
    // =========================================================================================
    /**
     * Matches "pay 《Element》[…]. When you do so, [followup]."
     * Used when an auto-ability's effect text begins with an explicit CP payment followed by
     * a conditional effect clause.
     * Groups: {@code cost} — the raw CP token(s); {@code followup} — the effect text after the condition.
     */
    static final Pattern PAY_CP_WHEN_DO_SO = Pattern.compile(
        "(?i)^\\s*pay\\s+(?<cost>(?:《[^》]+》\\s*)+)[.!]?\\s+When\\s+you\\s+do\\s+so[,.]?\\s+(?<followup>.+)$",
        Pattern.DOTALL
    );
    /**
     * Matches "[you may pay 《X》.] if you don't pay 《X》, [consequence]" — an optional cost the
     * ability's controller may pay to avert a consequence: Umaro 15-107H and Cecil 15-073H (《C》),
     * Umaro 8-024C (《Ice》), Leon 28-056C and Vincent 2-078R (《N》). An offer clause printed ahead
     * of the gate is absorbed, since it names the same cost the gate then tests.
     *
     * <p>The comma after the cost is required: it separates this gate from Ultimecia 27-092H's
     * "if you don't pay 《1》 for each CP required to cast chosen Forward…", whose per-CP cost this
     * pattern must not claim.
     * <p>Opus 30 prints the same choice as "you pay 《X》 or [consequence]" (30-077R Zack's "you pay
     * 《3》 or put Zack into the Break Zone"): the same payer, deciding the same way. That wording
     * takes the {@code paycost} and {@code payconsequence} groups; read either through
     * {@link ActionResolverCost#tryParseIfNotPayOrElse}.
     * <ul>
     *   <li>Group {@code cost}        — the token inside 《》: a number, an element name, or "C"</li>
     *   <li>Group {@code consequence} — what happens when the cost goes unpaid</li>
     * </ul>
     */
    static final Pattern IF_NOT_PAY_OR_ELSE = Pattern.compile(
        "(?i)^(?:(?:you\\s+may\\s+)?(?:pay\\s+《[^》]+》[.!]?\\s+)?" +
        "if\\s+you\\s+don'?t\\s+pay\\s+《(?<cost>[^》]+)》\\s*,\\s+(?<consequence>.+)" +
        "|you\\s+pay\\s+《(?<paycost>[^》]+)》\\s+or\\s+(?<payconsequence>.+))$",
        Pattern.DOTALL
    );
    /**
     * "if you don't remove N [filters] from your Break Zone from the game, [consequence]" — the
     * {@link #IF_NOT_PAY_OR_ELSE} shape with a Break Zone removal as the price. 19-002L Ace is the
     * only printing. Group {@code removal} is handed whole to the Break Zone removal parser.
     */
    static final Pattern IF_NOT_REMOVE_FROM_BZ_OR_ELSE = Pattern.compile(
        "(?i)^if\\s+you\\s+don'?t\\s+(?<removal>remove\\s+\\d+\\s+[^,]+?\\s+(?:in|from)\\s+your\\s+Break\\s+Zone" +
        "\\s+from\\s+the\\s+game)\\s*,\\s+(?<consequence>.+)$",
        Pattern.DOTALL
    );
    /**
     * Matches "You may pay 《Element》[《Element》…]. If you do so, [effect]." — an optional CP
     * payment followed by a conditional target action, used as the followup inside
     * {@link #tryParseChooseCharacter}.
     *
     * <p>The run may repeat one element: 7-067L Galuf prints 《Earth》《Earth》, and matching only a
     * single token left the whole gate unread, so the compulsion behind it was picked up as an
     * ordinary secondary and applied without anyone paying for it. Group {@code repeat} holds the
     * extra tokens, counted by the handler; a run naming two <em>different</em> elements is not
     * matched, because the payment charges one element at a time.
     *
     * <p>Groups: {@code element} — the element name (e.g. "Ice"); {@code repeat} — any further
     * copies of it; {@code effect} — the conditional action text.
     */
    static final Pattern FOLLOWUP_YOU_MAY_PAY_ELEMENT_IF_DO_SO = Pattern.compile(
        // The optional generic tail is 7-018L Lann's 《Fire》《Fire》《Fire》《1》.
        "(?i)^You\\s+may\\s+pay\\s+《(?<element>[^》\\d]+)》(?<repeat>(?:\\s*《\\k<element>》)*)" +
        "(?:\\s*《(?<generic>\\d+)》)?[.!]?\\s+" +
        "If\\s+you\\s+do\\s+so[,.]?\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * {@link #FOLLOWUP_YOU_MAY_PAY_ELEMENT_IF_DO_SO} with a cost of generic CP only — 3-030L Kuja's
     * "You may pay 《1》. If you do so, dull it.". Groups: {@code generic}, {@code effect}.
     */
    static final Pattern FOLLOWUP_YOU_MAY_PAY_GENERIC_IF_DO_SO = Pattern.compile(
        "(?i)^You\\s+may\\s+pay\\s+《(?<generic>\\d+)》[.!]?\\s+" +
        "If\\s+you\\s+do\\s+so[,.]?\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * "deal it damage equal to [Card Name]'s power" as the payoff of
     * {@link #FOLLOWUP_YOU_MAY_PAY_ELEMENT_IF_DO_SO} — 7-018L Lann. Anchored: the payoff is the whole
     * remainder of that followup.
     */
    static final Pattern FOLLOWUP_DAMAGE_EQUAL_TO_NAMED_POWER = Pattern.compile(
        "(?i)^deal\\s+it\\s+damage\\s+equal\\s+to\\s+(?<card>[^.]+?)'s\\s+power\\s*[.!]?$"
    );
    /**
     * Matches "You may play [filters] from your hand onto the field. If you do so, [effect]." — the
     * play-from-hand sibling of {@link #FOLLOWUP_YOU_MAY_PAY_ELEMENT_IF_DO_SO}, and used the same
     * way: as the followup inside {@link #tryParseChooseCharacter}, where the payoff's "it" is the
     * Forward the choose header already named rather than the card just played. 2-097H Al-Cid is
     * the printing — "choose 1 active Forward opponent controls. You may play 1 Lightning Forward of
     * cost 3 or less from your hand onto the field. If you do so, deal it 6000 damage."
     *
     * <p>The play clause is captured whole rather than re-specified here, so
     * {@link #PLAY_FROM_HAND_PATTERN} reads its element, cost and job filters — this pattern only
     * has to find the two halves and keep them together.
     *
     * <p>Anchored end to end. Split at the ". ", the play clause reads as unhandled and the payoff
     * as an ordinary secondary, which is how Al-Cid dealt his 6000 damage whether or not a Forward
     * was ever played — the optional half of the sentence being the half that was dropped.
     *
     * <p>Groups: {@code play} — the play clause, handed back to {@code parse}; {@code effect} — the
     * conditional action text.
     */
    static final Pattern FOLLOWUP_MAY_PLAY_FROM_HAND_IF_DO_SO = Pattern.compile(
        "(?i)^You\\s+may\\s+(?<play>play\\s+.+?\\s+from\\s+(?:your|his/her|his|her|their)\\s+hand\\s+" +
        "onto\\s+the\\s+field)[.!]\\s+If\\s+you\\s+do\\s+so[,.]?\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * Matches a Choose followup "You may return N &lt;type&gt; you control to its owner's hand. If
     * you do so, &lt;action on the chosen card&gt;." — 6-119C Chime. The return is read by
     * {@link #RETURN_OWN_TYPE_TO_OWNERS_HAND}. Groups: {@code ret} (with its "You may"),
     * {@code effect}.
     */
    /**
     * "You may put 1 &lt;what&gt; into the Break Zone | return 1 &lt;what&gt; to its owner's hand.
     * If you do so, &lt;effect&gt;." inside a choose followup — 7-020C Lulu, 4-087R Delita, 2-051L
     * Vaan. {@code what} is read by {@link #OWN_PAY_FILTER}.
     */
    static final Pattern FOLLOWUP_MAY_PAY_OWN_CARD_IF_DO_SO = Pattern.compile(
        "(?i)^You\\s+may\\s+(?<verb>put|return)\\s+1\\s+(?<what>.+?)\\s+"
            + "(?:into\\s+the\\s+Break\\s+Zone|to\\s+(?:its|their)\\s+owners?(?:'s|')?\\s+hands?)[.!]\\s+"
            + "If\\s+you\\s+do\\s+so[,.]?\\s+(?<effect>[^.]+?)[.!]?$"
    );

    /**
     * The card a {@link #FOLLOWUP_MAY_PAY_OWN_CARD_IF_DO_SO} price names, with "you control" and
     * "of your" already removed: "Backup of cost 2 or less", "Backup other than Lulu", "Forwards of
     * the same cost other than Delita".
     */
    static final Pattern OWN_PAY_FILTER = Pattern.compile(
        "(?i)^(?<type>Forwards?|Backups?|Monsters?|Characters?)"
            + "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+(?<cmp>less|more))?"
            + "(?<same>\\s+of\\s+the\\s+same\\s+cost)?"
            + "(?:\\s+other\\s+than\\s+(?<other>.+))?$"
    );

    static final Pattern FOLLOWUP_MAY_RETURN_OWN_IF_DO_SO = Pattern.compile(
        "(?i)^(?<ret>You\\s+may\\s+return\\s+\\d+\\s+(?:Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control\\s+" +
        "to\\s+(?:its|their)\\s+owners?(?:'s|')?\\s+hands?)[.!]\\s+If\\s+you\\s+do\\s+so[,.]?\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * Matches "[primary action]. Then, if you don't pay 《1》 for each CP required to cast chosen
     * [type], put it into the Break Zone." (Ultimecia 27-092H) — a followup whose cost is the
     * chosen card's own cost, so it can only be priced once the target is known.
     * Group {@code primary} — the action applied to the target before the cost is demanded.
     */
    /**
     * "&lt;action&gt;. Remove as many cards from the top of your deck from the game as the CP required
     * to cast the chosen Forward." (24-074C Odin) and "… Remove the top N cards of your deck from
     * the game for each CP required to cast the chosen Forward." (27-078R Kylma). Group
     * {@code per}: cards per CP, absent for Odin's one. Anchored end to end: REMOVE_TOP_OF_DECK_FROM_GAME
     * find()s Kylma's opening words and removes a flat 2.
     */
    static final Pattern FOLLOWUP_THEN_REMOVE_TOP_DECK_PER_CHOSEN_COST = Pattern.compile(
        "(?i)^(?<primary>.+?[.!])\\s+Remove\\s+(?:as\\s+many\\s+cards\\s+from\\s+the\\s+top\\s+of\\s+your\\s+deck\\s+" +
        "from\\s+the\\s+game\\s+as\\s+the|the\\s+top\\s+(?<per>\\d+)\\s+cards?\\s+of\\s+your\\s+deck\\s+from\\s+the\\s+game\\s+" +
        "for\\s+each)\\s+CP\\s+required\\s+to\\s+cast\\s+the\\s+chosen\\s+(?:Forward|Character)[.!]?$",
        Pattern.DOTALL
    );
    static final Pattern FOLLOWUP_THEN_PAY_PER_TARGET_COST_OR_BREAK = Pattern.compile(
        "(?i)^(?<primary>.+?)[.!]\\s*Then[,.]?\\s+if\\s+you\\s+don'?t\\s+pay\\s+《1》\\s+for\\s+each\\s+CP\\s+" +
        "required\\s+to\\s+cast\\s+(?:the\\s+)?chosen\\s+\\w+\\s*,\\s+put\\s+it\\s+into\\s+the\\s+Break\\s+Zone[.!]?$",
        Pattern.DOTALL
    );
    /**
     * Matches "If your opponent doesn't pay 《N》, [target action]." — the followup inside
     * {@link #tryParseChooseCharacter} (e.g. Arkasodara: "choose 1 dull Forward. If your opponent
     * doesn't pay 《3》, break it."). The opponent may pay {@code cost} CP in full to prevent the
     * action; otherwise it runs against the chosen target(s).
     * Groups: {@code cost} — CP amount; {@code effect} — the target action text (e.g. "break it").
     */
    static final Pattern FOLLOWUP_IF_OPP_NOT_PAY_ACTION = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+doesn'?t\\s+pay\\s+《\\s*(?<cost>\\d+)\\s*》,?\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * "If your opponent doesn't discard N card(s), [target action]." — 17-041C Yotsuyu, the
     * discard-priced form of {@link #FOLLOWUP_IF_OPP_NOT_PAY_ACTION}. The reactive "…, cancel its
     * effect" printings (18-081H Melusine) are about a Stack entry and never reach a followup.
     * Groups: {@code count} — cards to discard; {@code effect} — the target action text.
     */
    static final Pattern FOLLOWUP_IF_OPP_NOT_DISCARD_ACTION = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+doesn'?t\\s+discard\\s+(?<count>\\d+)\\s+cards?,?\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    static final Pattern DRAW_DISCARD_RETRIGGER_IF_CARD_NAME = Pattern.compile(
        "(?i)^Draw\\s+(?<draw>\\d+)\\s+cards?\\s+then\\s+discard\\s+(?<discard>\\d+)\\s+cards?[.!]?\\s+" +
        "If\\s+you\\s+discard\\s+a\\s+Card\\s+Name\\s+(?<name>.+?)\\s+by\\s+this\\s+effect,\\s+" +
        "trigger\\s+this\\s+auto-ability\\s+again[.!]?\\s*$"
    );

    // =========================================================================================
    // Sentence splitting and trailing clauses
    // =========================================================================================
    /**
     * An ability ending in a standalone "[Then,] draw N card(s)." sentence, split into the leading
     * effect ({@code head}) and the draw ({@code draw}).
     *
     * <p>Exists because a pattern matching only the leading sentences claims the whole ability —
     * matchers run with {@code find()} — and {@code parse()} then returns without ever reaching its
     * sentence-splitting fallback, so the draw is silently discarded. 19-126C Shadow Lord's "your
     * opponent discards 1 card. Draw 1 card." draws nothing today.
     *
     * <p>{@code head} is greedy so the split is taken at the <em>last</em> sentence boundary. The
     * draw group is anchored to the end and admits nothing after the count, which keeps this off
     * "draw 1 card, then discard 1 card." and off conditional forms like "…, also draw 1 card."
     * — both are single effects with their own handling, not a trailing addition.
     */
    /**
     * "If the cost paid to cast [Self] included [Element] CP, [effect]" — Selkie 13-044C, who
     * prints one of these for Fire and another for Earth.
     *
     * <p>The per-Element sibling of {@link #CAST_PAYMENT_ELEMENTS_GATE}, which counts how many
     * distinct Elements paid rather than asking after a particular one.
     *
     * <p>Reads "cast" or "play": the two printings are the same rule a decade apart — Opus 7 says
     * "the cost paid to play", Opus 13 says "to cast" — and reading only the later wording left
     * the whole of the Opus 7 cycle ungated, 7-003C Red Mage discarding and 7-122C Mime granting
     * +2000 power whatever the cost was paid with.
     *
     * <p>Anchored end to end and read before anything else, because the gate is a prefix and every
     * parser below matches with {@code find()}: Selkie's Earth clause was already being claimed off
     * its tail by the board-wide power grant, applying to every Forward whatever the cast was paid
     * with. {@code inner} is greedy and so swallows any further gate clauses in a chain of them;
     * {@link #CAST_PAYMENT_ELEMENT_CP_GATE_CLAUSE} is what splits those apart.
     * Groups: {@code name}, {@code element}, {@code inner}.
     */
    static final Pattern CAST_PAYMENT_ELEMENT_CP_GATE = Pattern.compile(
        "(?i)^If\\s+the\\s+cost\\s+paid\\s+to\\s+(?:cast|play)\\s+(?<name>.+?)\\s+included\\s+" +
        "(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+CP,\\s+(?<inner>.+)$"
    );

    /**
     * The gate clause of {@link #CAST_PAYMENT_ELEMENT_CP_GATE} on its own — without the effect it
     * guards, and without anchors, so it can be located rather than only matched whole.
     *
     * <p>Two callers need that. 9-123L Chaos (MOBIUS) prints three gates in one ability, one per
     * Element, and the anchored pattern's greedy {@code inner} reads the second and third as part
     * of the first one's effect; scanning with this pattern splits the ability at each gate. And
     * both cycles also print the gate as a <em>choose followup</em> ("choose up to 2 Forwards. If
     * the cost paid to cast Clavat included Ice CP, Freeze them."), where it has to be recognised
     * at the head of the followup and stripped off it.
     * Groups: {@code name}, {@code element}.
     */
    static final Pattern CAST_PAYMENT_ELEMENT_CP_GATE_CLAUSE = Pattern.compile(
        "(?i)If\\s+the\\s+cost\\s+paid\\s+to\\s+(?:cast|play)\\s+(?<name>.+?)\\s+included\\s+" +
        "(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+CP,\\s+"
    );

    /**
     * A choose followup that hands the chosen card a quoted ability for the turn, in either printed
     * word order: "Until the end of the turn, it gains "[ability]"." (24-084R Behemoth) and
     * "It gains "[ability]" until the end of the turn." (23-049C Ninja, 25-041C Thief).
     *
     * <p>Both {@code pre} and {@code post} are optional so one pattern covers the two orders, but
     * a match with neither is a <em>permanent</em> grant and a different effect — the branch reading
     * this must reject that case rather than treat it as this one.
     *
     * <p>The quotation may be single-quoted: a card that prints this sentence inside a quoted
     * option ({@code select 1 of the 2 following actions}) has already spent its double quotes on
     * the outer level, so 25-041C Thief nests the grant in apostrophes. Group {@code granted}
     * carries the double-quoted form and {@code gq} the single-quoted one — a named group cannot be
     * spelled twice, so the branch takes whichever is non-null.
     *
     * <p>Captures the quotation only. Whether the engine can honour what is inside it is the
     * branch's question, not this pattern's: a grant of an ability nothing reads has to keep
     * falling through the chain and be reported as unhandled, rather than being accepted here and
     * resolving as a silent no-op.
     *
     * <p>"They gain" as well as "it gains", for the printings whose choose takes more than one
     * card — 29-068L Titan (XVI)'s "choose up to 3 Forwards. They gain …". The grant is applied per
     * chosen card either way, so the two spellings mean the same thing to the branch reading this.
     */
    static final Pattern FOLLOWUP_GAINS_QUOTED_ABILITY_UNTIL_EOT = Pattern.compile(
        "(?i)(?<pre>Until\\s+the\\s+end\\s+of\\s+the\\s+turn,?\\s+)?(?:it\\s+gains|they\\s+gain)\\s+" +
        "(?:\"(?<granted>[^\"]+)\"|'(?<gq>[^']+)')" +
        "(?<post>\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?"
    );
    /**
     * The mass form of the grant above: "All the Forwards you control gain "[ability]" until the
     * end of the turn." — 23-049C Ninja's replacement clause; "Until the end of the turn, all the
     * Forwards [of &lt;filter&gt;] you control gain "When this Forward attacks, …"" — 20-006C
     * Blacksmith, 23-126L Edge. The turn scope leads or trails; {@code filter} is read by
     * {@code ownForwardUnionFilter}.
     *
     * <p>Anchored at both ends, unlike the followup twin, because this is a whole effect rather
     * than the tail of a choose. Read ahead of {@link #ALL_FIELD_QUOTED_PROTECTION_GRANT}, which
     * matches the same sentence shape but only resolves quotations that are protections — it
     * declines this one, and the ordering keeps that from being an accident.
     */
    static final Pattern ALL_OWN_FORWARDS_GAIN_QUOTED_ABILITY_EOT = Pattern.compile(
        "(?i)^(?<pre>Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?All\\s+(?:the\\s+)?Forwards" +
        "(?:\\s+of\\s+(?<filter>[^\"]+?))?\\s+you\\s+control\\s+gain\\s+" +
        "(?:\"(?<granted>[^\"]+)\"|'(?<gq>[^']+)')" +
        "(?<post>\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?[.!]?$"
    );
    /**
     * One sentence of a choose followup granting two quotations to the chosen card: "[Until the end
     * of the turn, ]it gains "&lt;a&gt;" and "&lt;b&gt;"[ until the end of the turn][.]" — at the start
     * of the followup or after a sentence end. Read by {@code splitTwoQuotedGrants}.
     */
    static final Pattern TWO_QUOTED_GRANTS_SENTENCE = Pattern.compile(
        "(?i)(?:^|(?<=[.!\"]\\s))(?<lead>Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?(?<subject>it\\s+gains|they\\s+gain)\\s+"
            + "\"(?<a>[^\"]+)\"\\s+and\\s+\"(?<b>[^\"]+)\"(?<trail>\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?[.!]?"
    );
    /**
     * "It gains "This Forward cannot be returned to its owner's hand by your opponent's Summons or
     * abilities." until the end of the turn." — 27-124S Cloud. Anchored: the whole followup.
     */
    static final Pattern FOLLOWUP_GAINS_QUOTED_CANNOT_BE_RETURNED = Pattern.compile(
        "(?i)^(?:Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?(?:it\\s+gains|they\\s+gain)\\s+\"This\\s+(?:Forward|Character)"
            + "\\s+cannot\\s+be\\s+returned\\s+to\\s+its\\s+owner's\\s+hand\\s+by\\s+your\\s+opponent's\\s+Summons\\s+or\\s+"
            + "abilities\\.?\"(?:\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?[.!]?$"
    );
    /** A granted clause that speaks of whatever receives it: "this Forward", "this Character". */
    static final Pattern GRANT_ABOUT_ITS_CARRIER = Pattern.compile("(?i)\\bthis\\s+(?:Forward|Character)\\b");
    /** "[Self] gains "&lt;quoted&gt;" until the end of your next turn." — 15-018C Sabin. */
    static final Pattern GAINS_QUOTED_UNTIL_END_OF_YOUR_NEXT_TURN = Pattern.compile(
        "(?i)^(?<subject>[^\"]+?)\\s+gains\\s+\"(?<quoted>[^\"]+)\"\\s+until\\s+the\\s+end\\s+of\\s+your\\s+next\\s+turn[.!]?$"
    );
    /** One term of an "all the Forwards of &lt;terms&gt;" filter: an Element, or a Job / Card Name / Category. */
    static final Pattern OWN_FORWARD_FILTER_TERM = Pattern.compile(
        "(?i)^(?:(?<kind>Job|Card\\s+Name|Category)\\s+(?<value>.+)|(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))$"
    );

    /**
     * The sentence boundary this family splits on: a period followed by a capitalised word.
     *
     * <p>Deliberately blind to the period inside a quoted granted ability, which never opens a new
     * sentence of the outer text and would break a grant in half. Every splitter here shares this
     * one constant so {@code parse()} and both reporting chains cut identically.
     */
    static final Pattern SENTENCE_BREAK = Pattern.compile("(?<=\\.)\\s+(?=[A-Z])");

    /**
     * A sentence that depends on the one before it, and so must never be resolved on its own.
     *
     * <p>Sentence-level composition is only sound for independent clauses. "Choose 1 Forward. Deal
     * it 3000 damage." parses as two sentences that each match a pattern, but splitting them loses
     * the link — the damage would no longer land on the chosen Forward. Anything matching this is
     * carrying a reference backwards, whether a pronoun ("it", "them", "those"), a demonstrative
     * ("that Forward"), a conditional callback ("if you do so", "by this effect") or an override
     * ("instead"), and blocks composition for the whole ability.
     */
    static final Pattern DEPENDS_ON_PREVIOUS_SENTENCE = Pattern.compile(
        // "their" is deliberately absent: it is usually a within-sentence possessive ("your
        // opponent discards 1 card from their hand"), so treating it as a backward reference
        // blocks composition on independent text. A genuine backward "their" is nearly always
        // paired with "them" or "they" ("Return them to their owners' hands"), which are listed.
        // "the former" / "the latter" name the two groups a preceding "Choose N X and N Y" picked,
        // and Raubahn 2-093H spells the same pair "the first one" / "the second". They are the
        // strongest backward reference the corpus prints and were the one class missing here:
        // Melvien 18-115L's "choose up to 2 Backups and up to 2 other Backups. Activate the former
        // and Freeze the latter." split cleanly into a selection and an orphaned pair of verbs,
        // which is exactly the failure this pattern exists to prevent.
        // "this damage" is the modifier form of the same thing: "Deal 7000 damage to all the
        // Forwards opponent controls. This damage cannot be reduced." (20-053H Number 128) split
        // into a damage effect and a sentence that parses to a no-op, so the ability dealt
        // ordinary reducible damage. The modifier is read by the damage parsers themselves, off
        // the whole text — they only need the text to still be whole when it reaches them.
        "(?i)\\b(?:it|its|them|they|those|these|this\\s+way|this\\s+damage|instead" +
        "|that\\s+(?:Forward|Backup|Monster|Character|Summon|card|player)" +
        "|if\\s+you\\s+do(?:\\s+so)?|when\\s+you\\s+do(?:\\s+so)?|by\\s+this\\s+effect" +
        "|the\\s+(?:former|latter|first|second)\\b" +
        "|the\\s+(?:chosen|revealed|added|removed|discarded|selected))\\b"
    );
    static final Pattern TRAILING_DRAW_SUFFIX = Pattern.compile(
        "(?is)^(?<head>.*[.!])\\s+(?:Then,?\\s+)?(?<draw>draw\\s+\\d+\\s+cards?)[.!]?\\s*$"
    );
    /**
     * An ability ending in a standalone "Gain 《C》[《C》…]." sentence, split into the leading effect
     * ({@code head}) and the crystals ({@code crystals}).
     *
     * <p>The same shape as {@link #TRAILING_DRAW_SUFFIX} and it exists for the same reason: the
     * crystal gain is a separate sentence appended to a complete effect, and whichever of the two
     * a pattern happens to match claims the whole ability under {@code find()}. 28-102R Princess
     * Sarah — "look at the top card of your deck. You may put it at the bottom of your deck. Then,
     * draw 1 card. Gain 《C》." — gained the crystal and did nothing else, because GAIN_CRYSTAL
     * matched the last sentence and parse() returned.
     *
     * <p>{@code head} is greedy, so the split is taken at the last sentence boundary and the head
     * may itself carry a trailing draw — the two composers nest. The gain is anchored to the end
     * and must start its own sentence, which keeps this off the mid-sentence conditional form
     * ("If your opponent has a 《C》, also gain 《C》.") that {@link #GAIN_CRYSTAL_IF_OPPONENT_HAS}
     * owns.
     */
    static final Pattern TRAILING_GAIN_CRYSTAL_SUFFIX = Pattern.compile(
        "(?is)^(?<head>.*[.!])\\s+Gain\\s+(?<crystals>(?:《C》)+)[.!]?\\s*$"
    );

    // =========================================================================================
    // Draw, discard and player damage
    // =========================================================================================
    /**
     * A Choose secondary, "Then, draw 1 card for each Forward you have dulled due to this ability."
     * — 12-093C Scholar. Anchored end to end; the Choose chain takes it only behind a Dull of
     * active Forwards, where the count is the number chosen.
     */
    static final Pattern SECONDARY_DRAW_PER_CHOSEN_DULLED = Pattern.compile(
        "(?i)^(?:Then,\\s+)?draw\\s+1\\s+card\\s+for\\s+each\\s+Forward\\s+you\\s+have\\s+dulled\\s+due\\s+to\\s+" +
        "this\\s+ability\\.?$"
    );
    /**
     * "Draw 1 card for each [type] you discarded to cast [Self]." — 13-120H Doga's "for each Summon
     * you discarded to cast Doga". Anchored end to end; {@code type} is a card type or "card".
     */
    static final Pattern DRAW_PER_TYPE_DISCARDED_TO_CAST = Pattern.compile(
        "(?i)^draw\\s+1\\s+card\\s+for\\s+each\\s+(?<type>Summon|Forward|Backup|Monster|card)\\s+you\\s+" +
        "discarded\\s+to\\s+cast\\s+(?<name>[^.]+?)\\.?\\s*$"
    );
    /** "Draw 1 card for every N [element] cards in your Break Zone." — 20-120C Fisher. Anchored end to end. */
    static final Pattern DRAW_PER_BREAK_ZONE_CARDS = Pattern.compile(
        "(?i)^draw\\s+(?<draw>\\d+)\\s+cards?\\s+for\\s+every\\s+(?<per>[1-9]\\d*)\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?cards?\\s+in\\s+your\\s+Break\\s+Zone\\.?\\s*$"
    );
    /**
     * "Draw N card(s)[, then discard M card(s)]." Refuses "… for each …": a count scaled by
     * something is a different effect, and read as a flat draw it ran as "Draw 1 card" whatever
     * the count came to (8-135H Ark). Refuses a ", then …" it does not read for the same reason:
     * 10-125H Leviathan's "then put 1 card from your hand on the top or bottom of your deck" was
     * dropped, and it kept both cards. Refuses an " and …", and a ", …" that is not ", then …",
     * for the same reason again: those are {@link #LEADING_DRAW_AND}'s, which reads the rest as
     * well (15-013L Firion's "draw 1 card, Firion gains +1000 power, …" lost everything after the
     * draw).
     *
     * <p>{@code cards?+} is possessive so the refusals hold for the plural: backing off to "card"
     * would leave the lookaheads looking at "s for each" and "s and", which none of them refuse.
     */
    static final Pattern DRAW_CARDS = Pattern.compile(
        "(?i)^Draw\\s+(\\d+)\\s+cards?+(?!\\s+for\\s+(?:each|every)\\b)(?![,.]?\\s*then\\s+(?!discard\\b))(?!\\s+and\\b)" +
        "(?!,\\s*(?!then\\b)\\S)" +
        "(?:\\s*[,.]?\\s*then\\s+discard\\s+(\\d+)\\s+cards?)?[.!]?"
    );

    /**
     * Matches "Draw N card(s) and [effect]." — 13-119L Sophie's "draw 1 card and Sophie deals your
     * opponent 1 point of damage", 21-133S's "draw 1 card and gain 《C》" — and its comma form,
     * 15-013L Firion's "draw 1 card, Firion gains +1000 power, Haste and First Strike. (…)". Never
     * ", then …", which {@link #DRAW_CARDS} reads. Anchored end to end; the rest has to parse whole.
     * <ul>
     *   <li>Group {@code count} — cards drawn</li>
     *   <li>Group {@code rest}  — the effect joined after the draw</li>
     * </ul>
     */
    static final Pattern LEADING_DRAW_AND = Pattern.compile(
        "(?i)^Draw\\s+(?<count>\\d+)\\s+cards?(?:\\s+and|,(?!\\s*then\\b))\\s+(?<rest>\\S.*?)\\s*$"
    );

    /**
     * Matches "If [condition], [effect]" where the condition holds no comma — the shape of the
     * leading-condition gates whose condition {@link ActionResolver#parseDamageInsteadCondition}
     * reads: 13-119L Sophie's "if Sophie has 10000 power or more, …", 7-010L Jecht's "if you have
     * at least 2 points of damage more than your opponent, …". Which conditions a gate accepts is
     * the gate's own decision.
     * <ul>
     *   <li>Group {@code cond}   — the condition, without "If" and the comma</li>
     *   <li>Group {@code effect} — what it guards, which has to parse whole</li>
     * </ul>
     */
    static final Pattern LEADING_CONDITION_GATE = Pattern.compile(
        "(?i)^If\\s+(?<cond>[^,]+),\\s+(?<effect>\\S.*?)\\s*$"
    );
    /**
     * Matches "Discard N card(s)[,] then draw M card(s)".
     * <ul>
     *   <li>Group 1 — number of cards to discard</li>
     *   <li>Group 2 — number of cards to draw afterward</li>
     * </ul>
     */
    static final Pattern DISCARD_THEN_DRAW = Pattern.compile(
        "(?i)^Discard\\s+(\\d+)\\s+cards?[,.]?\\s+then\\s+draw\\s+(\\d+)\\s+cards?[.!]?"
    );
    /**
     * Matches "&lt;subject&gt; deals your opponent N point(s) of damage.", the bare imperative
     * spelling of the same effect, "Deal your opponent N point(s) of damage." (Palom 2-015H), and
     * the one printing that puts the recipient last — 3-088L Delita's "deal 1 point of damage to
     * your opponent."
     *
     * <p>{@code amountTo} carries that last spelling, a second group because Java forbids two of
     * one name; {@link ActionResolverDamage#tryParseDealPlayerDamageToOpponent} reads whichever the
     * text filled. The corpus's other seventy "damage to your opponent" texts are all the
     * <em>trigger</em> "when X deals damage to your opponent", which state no number and so cannot
     * satisfy this arm.
     *
     * <p>Group {@code subject} is read loosely here and checked by the parser
     * ({@link ActionResolverDamage#namesTheDealer}): every printing names a card, so a subject that
     * is no card name — 13-119L Sophie's "if Sophie has 10000 power or more, draw 1 card and
     * Sophie" — is a condition or a second effect in front of the damage, not a dealer. An "also"
     * after the name is not part of it: 19-138S Lightning's "Lightning also deals …".
     * <ul>
     *   <li>Group {@code subject} — the card dealing the damage; absent for the imperative "Deal"</li>
     *   <li>Group {@code amount} / {@code amountTo} — damage points dealt to the opponent player</li>
     * </ul>
     */
    static final Pattern DEAL_PLAYER_DAMAGE_TO_OPPONENT = Pattern.compile(
        "(?i)^(?:(?:(?<subject>.+?)(?:\\s+also)?\\s+deals?|Deal)\\s+your\\s+opponent\\s+(?<amount>\\d+)\\s+points?\\s+of\\s+damage" +
        "|Deal\\s+(?<amountTo>\\d+)\\s+points?\\s+of\\s+damage\\s+to\\s+your\\s+opponent)[.!]?$"
    );
    /**
     * Matches "&lt;subject&gt; deals you N point(s) of damage." or "receive N point(s) of damage."
     * <ul>
     *   <li>Group {@code amount} — number of damage points dealt to the ability user</li>
     * </ul>
     *
     * <p>The subject is {@code [^.!]+?} rather than {@code .+?} so it cannot span a sentence
     * boundary. Its parser uses {@code matches()}, which reads as an anchor, but {@code .+?}
     * matches periods — so the anchor bought nothing and the pattern behaved like {@code find()}
     * over a whole multi-sentence ability, claiming it off its last clause and discarding
     * everything in front. 17-079L Shadow Lord resolved to this damage rider alone, with his
     * naming and his sweep dropped and the "when 3 or more … by this effect" condition on the
     * rider gone with them; 16-089H Zack lost the Character he plays. The corpus check is
     * {@code tools/probes/SelfDamageScan.java}.
     */
    static final Pattern DEAL_PLAYER_DAMAGE_TO_SELF = Pattern.compile(
        "(?i)(?:[^.!]+?\\s+deals?\\s+you|receive)\\s+(?<amount>\\d+)\\s+points?\\s+of\\s+damage[.!]?"
    );

    // =========================================================================================
    // Board-wide damage
    // =========================================================================================
    /** "and 2000 damage to Dark Knight." after a {@link #DEAL_DAMAGE_TO_FORWARDS} (5-115C). Groups {@code amount}, {@code name}. */
    static final Pattern AND_DAMAGE_TO_SELF = Pattern.compile(
        "(?i)^and\\s+(?<amount>\\d+)\\s+damage\\s+to\\s+(?<name>[^.!]+?)[.!]?$");
    /**
     * Matches: "Deal X damage to all [the] [condition] Forwards [of cost N [or less|more]] [other than Job Y] [opponent controls]"
     * <ul>
     *   <li>Group {@code amount}     — numeric damage value</li>
     *   <li>Group {@code condition}  — optional "damaged", "dull", "attacking", or "blocking"</li>
     *   <li>Group {@code cost}       — optional cost filter value</li>
     *   <li>Group {@code costlist}   — the costs after the first of "cost 3, 6 and 9" (14-115L Shinryu)</li>
     *   <li>Group {@code costcmp}    — optional comparison: "less" or "more"</li>
     *   <li>Group {@code excludejob} — optional job name to exclude, from "other than Job Y"</li>
     *   <li>Group {@code opponent}   — present when "opponent controls" appears</li>
     * </ul>
     */
    static final Pattern DEAL_DAMAGE_TO_FORWARDS = Pattern.compile(
        "(?i)Deal\\s+(?<amount>\\d+)\\s+damage\\s+to\\s+all(?:\\s+the)?\\s+" +
        "(?:(?<condition>damaged|dull|attacking|blocking|active)\\s+)?" +
        "Forwards?" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)" +
        "(?:(?<costlist>(?:\\s*,\\s*\\d+)*,?\\s+(?:and|or)\\s+\\d+)|\\s+or\\s+(?<costcmp>less|more))?)?" +
        "(?:\\s+other\\s+than\\s+Job\\s+(?<excludejob>.+?)(?=\\s+(?:your\\s+)?opponent\\s+controls\\b|[.!]?$))?" +
        // Exclusion by card name, read after the Job arm so "other than Job X" still prefers it.
        // Without it find() ended at "Forwards" and dropped the clause, and 14-011H Susano, Lord of
        // the Revel dealt its own 9000 damage to itself along with everything else.
        "(?:\\s+other\\s+than\\s+(?<excludename>[^.!]+?)(?=\\s+(?:your\\s+)?opponent\\s+controls\\b|[.!]?$))?" +
        "(?:\\s+(?<opponent>(?:your\\s+)?opponent\\s+controls))?" +
        "[.!]?"
    );
    /**
     * Shantotto 4-083L: "deal the same amount of damage to all the Forwards other than [Self]."
     * with her remove-from-game rider optionally trailing it.
     *
     * <p>"The same amount" is the damage she has just been dealt — a number the text never states,
     * only the event knows, and which reaches the effect as the entry's {@code xValue}. That is
     * why this cannot go through the fixed-amount mass-damage family however its exclusion is
     * widened.
     *
     * <p>The rider is a replacement armed on each Forward as it is dealt the damage, so a lethal
     * hit is already covered when it breaks. Groups: {@code card}; {@code rider}, present when the
     * remove-from-game sentence trails.
     */
    static final Pattern DEAL_SAME_AMOUNT_TO_ALL_FORWARDS_EXCEPT = Pattern.compile(
        "(?i)^deal\\s+the\\s+same\\s+amount\\s+of\\s+damage\\s+to\\s+all(?:\\s+the)?\\s+Forwards?\\s+" +
        "other\\s+than\\s+(?<card>[^.!]+?)[.!]" +
        "(?<rider>\\s*If\\s+(?:a|the)\\s+Forward\\s+damaged\\s+by\\s+this\\s+ability\\s+is\\s+put\\s+" +
        "(?:from\\s+the\\s+field\\s+)?into\\s+the\\s+Break\\s+Zone\\s+" +
        "(?:this\\s+turn|(?:on|during)\\s+the\\s+same\\s+turn),\\s+" +
        "remove\\s+it\\s+from\\s+the\\s+game\\s+instead[.!]?)?\\s*$"
    );
    /**
     * Matches "Deal N damage for every M &lt;type&gt; you control to all the Forwards opponent
     * controls." — 20-110H Hippokampos. Anchored: the count is the whole point of the sentence.
     * Groups: {@code per}, {@code group}, {@code type}.
     */
    static final Pattern DEAL_DAMAGE_PER_GROUP_TO_ALL_OPP_FORWARDS = Pattern.compile(
        "(?i)^Deal\\s+(?<per>\\d+)\\s+damage\\s+for\\s+every\\s+(?<group>\\d+)\\s+" +
        "(?<type>Characters?|Forwards?|Backups?|Monsters?)\\s+you\\s+control\\s+" +
        "to\\s+all(?:\\s+the)?\\s+Forwards\\s+(?:your\\s+)?opponent\\s+controls[.!]?\\s*$"
    );
    /** Matches "Deal N damage to [all] Forwards of all Elements except [Element]." */
    static final Pattern DEAL_DAMAGE_TO_FORWARDS_EXCEPT_ELEMENT = Pattern.compile(
        "(?i)Deal\\s+(?<amount>\\d+)\\s+damage\\s+to\\s+(?:all(?:\\s+the)?\\s+)?Forwards?\\s+" +
        "of\\s+all\\s+Elements?\\s+except\\s+(?<excludeelem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)[.!]?"
    );
    /**
     * Matches "Remove from the game all the Forwards on the field other than [elem1] and [elem2].
     * Then, remove from the top of your deck twice the number of cards removed by the previous effect."
     * Groups: {@code elem1}, {@code elem2}.
     */
    static final Pattern RFP_ALL_FWD_EXCEPT_ELEMENTS_THEN_TWICE_DECK = Pattern.compile(
        "(?i)Remove\\s+from\\s+(?:the\\s+)?game\\s+all\\s+(?:the\\s+)?Forwards?\\s+on\\s+(?:the\\s+)?field\\s+" +
        "other\\s+than\\s+(?<elem1>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+and\\s+(?<elem2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)[.!]?\\s*" +
        "Then,?\\s+remove\\s+from\\s+the\\s+top\\s+of\\s+your\\s+deck\\s+twice\\s+the\\s+number\\s+of\\s+cards\\s+removed\\s+by\\s+(?:the\\s+)?previous\\s+effect[.!]?"
    );
    /** Matches "No Forward of cost N or less/more can attack this turn." */
    static final Pattern NO_FORWARD_COST_CANNOT_ATTACK = Pattern.compile(
        "(?i)No\\s+Forward(?:\\s+of\\s+cost\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<costcmp>less|more))?)?\\s+can\\s+attack\\s+this\\s+turn[.!]?"
    );
    /** Matches "During this turn, the Forwards you control cannot be chosen by EX Bursts." */
    static final Pattern OWN_FORWARDS_CANNOT_BE_CHOSEN_BY_EX_BURST = Pattern.compile(
        "(?i)During\\s+this\\s+turn,?\\s+the\\s+Forwards?\\s+you\\s+control\\s+cannot\\s+be\\s+chosen\\s+by\\s+EX\\s+Bursts?[.!]?"
    );
    /**
     * "All Forwards cannot be chosen by Summons' EX Bursts or Characters' EX Bursts this turn."
     * — 5-075L Wol's fourth option.
     *
     * <p>The two halves are every EX Burst there is, since an EX Burst belongs to a Summon or to a
     * Character, so the pair is read as one blanket rather than as two shields to combine. Both are
     * required all the same: a future printing naming only one of them would be a narrower card,
     * and matching it here would make it the wider one.
     *
     * <p>Unlike {@link #OWN_FORWARDS_CANNOT_BE_CHOSEN_BY_EX_BURST} beside it, this names no
     * controller on either side — every Forward is covered, against either player's EX Bursts.
     */
    static final Pattern ALL_FORWARDS_CANNOT_BE_CHOSEN_BY_EX_BURSTS = Pattern.compile(
        "(?i)^All\\s+(?:the\\s+)?Forwards?\\s+cannot\\s+be\\s+chosen\\s+by\\s+" +
        "Summons'?\\s+EX\\s+Bursts?\\s+or\\s+Characters'?\\s+EX\\s+Bursts?\\s+this\\s+turn[.!]?$"
    );
    /**
     * Matches "EX Bursts of cards put into the Damage Zone due to this &lt;ability|damage&gt;
     * cannot be used."
     *
     * <p>6-017C Bahamut says "this damage", naming the point of player damage the sentence before
     * it deals; every other printing says "this ability". They come to the same suppression here,
     * because the ability {@code suppressExBurstsThisAbility} scopes to is the one resolution that
     * dealt the damage — nothing else in Bahamut's text puts a card into a Damage Zone.
     */
    static final Pattern EX_BURST_SUPPRESSION_PATTERN = Pattern.compile(
        "(?i)EX\\s+Bursts?\\s+of\\s+cards?\\s+put\\s+into\\s+the\\s+Damage\\s+Zone\\s+due\\s+to\\s+this\\s+" +
        "(?:ability|damage)\\s+cannot\\s+be\\s+used[.!]?"
    );
    /**
     * Alternate word order: "Deal all [the] [condition] Forwards [of cost N] [other than Job Y] [opponent controls] X damage."
     * Same named groups as {@link #DEAL_DAMAGE_TO_FORWARDS} so {@link #tryParseDealDamageToForwards} can share extraction logic.
     */
    static final Pattern DEAL_DAMAGE_TO_FORWARDS_ALT = Pattern.compile(
        "(?i)Deal\\s+all(?:\\s+the)?\\s+" +
        "(?:(?<condition>damaged|dull|attacking|blocking|active)\\s+)?" +
        "Forwards?" +
        "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)" +
        "(?:(?<costlist>(?:\\s*,\\s*\\d+)*,?\\s+(?:and|or)\\s+\\d+)|\\s+or\\s+(?<costcmp>less|more))?)?" +
        "(?:\\s+other\\s+than\\s+Job\\s+(?<excludejob>.+?)(?=\\s+(?:your\\s+)?opponent\\s+controls\\b|\\s+\\d+\\s+damage))?" +
        // Carried alongside its sibling's arm so the two patterns expose the same group set: the
        // parser reads whichever one matched, and a group missing from this one is not an absent
        // filter but an IllegalArgumentException on every card that reaches this wording.
        "(?:\\s+other\\s+than\\s+(?<excludename>.+?)(?=\\s+(?:your\\s+)?opponent\\s+controls\\b|\\s+\\d+\\s+damage))?" +
        "(?:\\s+(?<opponent>(?:your\\s+)?opponent\\s+controls))?" +
        "\\s+(?<amount>\\d+)\\s+damage[.!]?"
    );
    /**
     * Matches: "Deal X damage for each &lt;multiplier&gt; to all [the] Forwards [opponent controls]",
     * where the multiplier is either a board count — "[Element]? [Category Y]? Type you control" —
     * or 17-057H Penelo's "card you have cast this turn".
     * <ul>
     *   <li>Group {@code base}      — base damage per matching card</li>
     *   <li>Group {@code cast}      — present when the multiplier is the turn's cast count, in
     *       which case every board-count group below is null</li>
     *   <li>Group {@code element}   — optional element filter ("Wind", "Fire", etc.)</li>
     *   <li>Group {@code category}  — optional category filter</li>
     *   <li>Group {@code chartype}  — Forwards/Backups/Monsters/Characters</li>
     *   <li>Group {@code condition} — optional "damaged"/"dull"/etc. target filter</li>
     *   <li>Group {@code opponent}  — present when "opponent controls" appears</li>
     * </ul>
     *
     * <p>The cast arm is an alternative to the whole board-count run rather than a filter within
     * it, because it answers a different question: what a player has done this turn, not what
     * stands on the field. Everything after "to all" is shared, which is the reason it lives here
     * rather than in a pattern of its own — the target scope, the state filter and the
     * cannot-be-reduced rider are identical, and Penelo would otherwise need a copy of all three.
     */
    static final Pattern DEAL_DAMAGE_TO_FORWARDS_FOR_EACH = Pattern.compile(
        "(?i)Deal\\s+(?<base>\\d+)\\s+damage\\s+for\\s+each\\s+" +
        "(?:" +
            "(?<cast>card\\s+you\\s+have\\s+cast\\s+this\\s+turn)" +
        "|" +
            "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
            "(?:Category\\s+(?<category>\\S+)\\s+)?" +
            "(?:Job\\s+(?<job>[^.,]+?)\\s+)?" +
            "(?<chartype>Forwards?|Characters?|Backups?|Monsters?)\\s+" +
            "(?:(?<oppcount>(?:your\\s+)?opponent\\s+controls)|you\\s+control)" +
        ")" +
        "\\s+to\\s+all(?:\\s+the)?\\s+" +
        "(?:(?<condition>damaged|dull|attacking|blocking|active)\\s+)?" +
        "Forwards?" +
        "(?:\\s+(?<opponent>(?:your\\s+)?opponent\\s+controls))?" +
        // 30-080L Shantotto spares herself.
        "(?:\\s+other\\s+than\\s+(?<excludename>[^.!]+?)(?=\\s*(?:[.!]|$)))?" +
        "[.!]?"
    );
    /**
     * The same sentence with its count at the end: "Deal 2000 damage to all the Forwards opponent
     * controls for each Job Archfiend Forward you control." (13-047H Barbariccia). Groups
     * {@code amount}, {@code scope} and {@code each} put it back in the order above.
     */
    static final Pattern DEAL_DAMAGE_TO_FORWARDS_TRAILING_FOR_EACH = Pattern.compile(
        "(?i)^Deal\\s+(?<amount>\\d+)\\s+damage\\s+(?<scope>to\\s+all\\s+[^.]*?Forwards?(?:\\s+(?:your\\s+)?opponent\\s+controls)?)" +
        "\\s+(?<each>for\\s+each\\s+[^.]+?)[.!]?$"
    );
    /**
     * Matches "For each Job [job] and[/or] Card [Nn]ame [name] you control, deal N damage to all Forwards [opponent controls]."
     * Groups: {@code job}, {@code cardname}, {@code amount}, {@code opponent}.
     */
    static final Pattern FOR_EACH_JOB_AND_NAME_DEAL_DAMAGE_TO_FORWARDS = Pattern.compile(
        "(?i)^For\\s+each\\s+Job\\s+(?<job>.+?)\\s+and(?:/or)?\\s+Card\\s+[Nn]ame\\s+(?<cardname>.+?)\\s+you\\s+control,?\\s+" +
        "deal\\s+(?<amount>\\d+)\\s+damage\\s+to\\s+all(?:\\s+the)?\\s+Forwards?" +
        "(?:\\s+(?<opponent>(?:your\\s+)?opponent\\s+controls))?[.!]?$"
    );
    /**
     * Matches "deal N damage for each Job X [and]/or [a] Card Name Y you control to all [the]
     * Forwards opponent controls."
     * Groups: {@code amount}, {@code job}, {@code cardname}.
     *
     * <p>Both conjunctions are printed for the same effect — 11-003R Cyan says "or", its Re-007C
     * reprint says "and/or" — so the sibling {@link #FOR_EACH_JOB_AND_NAME_DEAL_DAMAGE_TO_FORWARDS}
     * spells it {@code and(?:/or)?} for the mirror-image word order.
     */
    static final Pattern DEAL_N_FOR_EACH_JOB_OR_NAME_TO_OPP_FORWARDS = Pattern.compile(
        "(?i)deal\\s+(?<amount>\\d+)\\s+damage\\s+for\\s+each\\s+" +
        "Job\\s+(?<job>.+?)\\s+(?:and/)?or\\s+(?:a\\s+)?Card\\s+[Nn]ame\\s+(?<cardname>.+?)\\s+you\\s+control\\s+" +
        "to\\s+all\\s+(?:the\\s+)?Forwards?(?:\\s+(?:your\\s+)?opponent\\s+controls)?[.!]?$"
    );
    /**
     * Matches "deal N damage and M more damage for each Card Name [name] in your Break Zone
     * to all [the] Forwards [opponent controls]."
     * Groups: {@code base} — fixed base damage; {@code per} — additional per copy; {@code cardname} — name filter;
     * {@code opponent} — present when "opponent controls" appears.
     */
    static final Pattern DEAL_BASE_PLUS_BZ_NAME_DAMAGE_TO_FORWARDS = Pattern.compile(
        "(?i)^deal\\s+(?<base>\\d+)\\s+damage\\s+and\\s+(?<per>\\d+)\\s+more\\s+damage\\s+" +
        "for\\s+each\\s+Card\\s+Name\\s+(?<cardname>.+?)\\s+in\\s+your\\s+Break\\s+Zone\\s+" +
        "to\\s+all(?:\\s+the)?\\s+Forwards?" +
        "(?:\\s+(?<opponent>(?:your\\s+)?opponent\\s+controls))?[.!]?$"
    );
    /**
     * Matches "Until the end of the turn, [CardName] gains [traits and] 'When [CardName] attacks,
     * [innerEffect]'" — grants the source card a temporary attack trigger for this turn, and
     * whatever keywords the same sentence hands it.
     * <ul>
     *   <li>Group {@code subject} — the card being granted, checked against the source by the parser</li>
     *   <li>Group {@code traits}  — optional keyword run ("Haste, First Strike and "), Lightning 1-141L</li>
     *   <li>Group {@code inner}   — the effect text inside the quoted auto-ability</li>
     * </ul>
     *
     * <p>The traits run ends in the "and" that joins it to the quotation, which is why it is part
     * of the group: without it the alternation could not tell "gains Haste and \"…\"" from a
     * subject that happens to end in a keyword name.
     */
    static final Pattern SELF_GAINS_WHEN_ATTACKS_EOT = Pattern.compile(
        "(?i)^Until\\s+the\\s+end\\s+of\\s+(?:the\\s+)?turn,?\\s+(?<subject>[^\"]+?)\\s+gains?\\s+" +
        "(?<traits>(?:Haste|First\\s+Strike|Brave)(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*\\s+and\\s+)?" +
        "\"(?<clause>When\\s+.+?\\s+attacks?,\\s+(?<inner>.+?))\"[.!]?$"
    );
    /**
     * Matches "Deal [N] damage to the Forward that blocks [CardName][.]"
     * Used by "is blocked" auto-abilities and action abilities that target the current combat blocker.
     * "… that blocks or is blocked by [CardName]" is {@link #DAMAGE_TO_BATTLE_PARTNER}'s.
     * <ul>
     *   <li>Group {@code amount} — fixed damage value</li>
     *   <li>Group {@code name}   — name of the card being blocked</li>
     * </ul>
     */
    static final Pattern DAMAGE_TO_COMBAT_BLOCKER = Pattern.compile(
        "(?i)Deal\\s+(?<amount>\\d+)\\s+damage\\s+to\\s+the\\s+Forward\\s+that\\s+blocks?\\s+(?!or\\s+is\\s+blocked\\s+by\\b)(?<name>.+?)[.!]?$"
    );
    /**
     * Matches 9-018R Bergan's "deal N damage to the Forward that blocks or is blocked by [Self]." —
     * the damage twin of {@link #BREAK_SELF_AND_BATTLE_PARTNER}, naming both roles because its
     * trigger, "When Bergan blocks or is blocked", fires in either.
     * <ul>
     *   <li>Group {@code amount} — the damage dealt</li>
     *   <li>Group {@code name}   — the card in Battle, checked against the source by the parser</li>
     * </ul>
     */
    static final Pattern DAMAGE_TO_BATTLE_PARTNER = Pattern.compile(
        "(?i)^Deal\\s+(?<amount>\\d+)\\s+damage\\s+to\\s+the\\s+Forward\\s+that\\s+blocks\\s+or\\s+is\\s+blocked\\s+by\\s+(?<name>.+?)[.!]?$"
    );
    /**
     * Matches "Deal each [condition] Forward[s] [opponent controls] damage equal to half of its power
     * [(round up to the nearest 1000)]."
     * <ul>
     *   <li>Group {@code condition} — optional "damaged", "dull", "attacking", or "blocking"</li>
     *   <li>Group {@code opponent}  — present when "opponent controls" appears</li>
     * </ul>
     */
    static final Pattern DEAL_HALF_POWER_DAMAGE_TO_FORWARDS = Pattern.compile(
        "(?i)Deal\\s+each(?:\\s+the)?\\s+" +
        "(?:(?<condition>damaged|dull|attacking|blocking)\\s+)?" +
        "Forwards?\\s+" +
        "(?<opponent>(?:your\\s+)?opponent\\s+controls\\s+)?" +
        "damage\\s+equal\\s+to\\s+half\\s+of\\s+its\\s+power" +
        "(?:\\s*\\(\\s*round\\s+up\\s+to\\s+the\\s+nearest\\s+1000\\s*\\))?" +
        "[.!]?"
    );
    /**
     * Matches "Deal each [condition] Forward[s] [opponent controls] damage equal to its power minus N."
     * Groups: {@code condition}, {@code opponent}, {@code amount}.
     */
    static final Pattern DEAL_POWER_MINUS_N_DAMAGE_TO_FORWARDS = Pattern.compile(
        "(?i)Deal\\s+each(?:\\s+the)?\\s+" +
        "(?:(?<condition>damaged|dull|attacking|blocking)\\s+)?" +
        "Forwards?\\s+" +
        "(?<opponent>(?:your\\s+)?opponent\\s+controls\\s+)?" +
        "damage\\s+equal\\s+to\\s+its\\s+power\\s+minus\\s+(?<amount>\\d+)" +
        "[.!]?"
    );
    /**
     * Matches "Choose up to N Forwards opponent controls. Deal 1 of them A damage, 1 of them B
     * damage, and 1 of them C damage." — Palom 3-016H's Meteor, the only printing that hands each
     * pick a <em>different</em> amount.
     *
     * <p>{@code tiers} is captured whole and re-scanned with {@link #TIERED_DAMAGE_ONE_OF_THEM}
     * rather than being spelled out as three groups, so the shape is not pinned to three amounts.
     * The count and the number of amounts are cross-checked by the parser, not here.
     */
    static final Pattern CHOOSE_TIERED_DAMAGE = Pattern.compile(
        "(?is)^Choose\\s+up\\s+to\\s+(?<count>\\d+)\\s+Forwards?\\s+" +
        "(?<opponent>(?:your\\s+)?opponent\\s+controls)\\s*[.!]\\s*" +
        "Deal\\s+(?<tiers>1\\s+of\\s+them\\s+\\d+\\s+damage" +
        "(?:\\s*,?\\s*(?:and\\s+)?1\\s+of\\s+them\\s+\\d+\\s+damage)+)\\s*[.!]?\\s*$"
    );
    /** One "1 of them N damage" term of {@link #CHOOSE_TIERED_DAMAGE}'s {@code tiers} group. */
    static final Pattern TIERED_DAMAGE_ONE_OF_THEM = Pattern.compile(
        "(?i)1\\s+of\\s+them\\s+(?<amount>\\d+)\\s+damage"
    );
    /**
     * Matches "Deal damage equal to half of [name]'s power to all [the] [condition] Forward[s]
     * [opponent controls] [(round up/down to the nearest 1000)]."
     * <ul>
     *   <li>Group {@code sourcename} — name of the card whose power determines damage</li>
     *   <li>Group {@code condition}  — optional "damaged", "dull", "attacking", or "blocking"</li>
     *   <li>Group {@code opponent}   — present when "opponent controls" appears</li>
     *   <li>Group {@code rounding}   — "up" or "down" (absent defaults to round down)</li>
     * </ul>
     */
    static final Pattern DEAL_HALF_SOURCE_POWER_DAMAGE_TO_FORWARDS = Pattern.compile(
        "(?i)Deal\\s+damage\\s+equal\\s+to\\s+half\\s+of\\s+(?<sourcename>.+?)'s\\s+power\\s+" +
        "to\\s+all(?:\\s+the)?\\s+" +
        "(?:(?<condition>damaged|dull|attacking|blocking)\\s+)?" +
        "Forwards?\\s*" +
        "(?<opponent>(?:your\\s+)?opponent\\s+controls)?\\s*" +
        "(?:\\(\\s*round\\s+(?<rounding>up|down)[^)]*\\))?\\s*" +
        "[.!]?"
    );

    // =========================================================================================
    // Cost reductions
    // =========================================================================================
    /**
     * Matches "During this turn, the cost required to cast your next [filter] is reduced by N
     * [(it cannot become 0)][.]"
     * <ul>
     *   <li>{@code element}  — optional element qualifier (e.g. "Wind")</li>
     *   <li>{@code category} — optional Category qualifier (e.g. "XIII")</li>
     *   <li>{@code job}      — optional Job qualifier (e.g. "Knight")</li>
     *   <li>{@code jobonly}  — a Job with no type word after it, "your next Job SOLDIER" — see
     *                          below for why it is a separate group and why it is read last</li>
     *   <li>{@code cardname} — specific card name (alternative to {@code type})</li>
     *   <li>{@code type}     — card type: Forward(s)/Backup(s)/Monster(s)/Summon(s)/card</li>
     *   <li>{@code amount}   — numeric reduction</li>
     *   <li>{@code floorone} — present when "(it cannot become 0)" clause is present</li>
     * </ul>
     *
     * <p>The type word is optional after a Job, for the reason
     * {@link #FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_ACTION} states: Job is a Character
     * attribute, so absent means Characters. Three printings spell it that way and all three were
     * this pattern's blind spot — 24-025L Genesis ("Job SOLDIER") and 12-128L Faris ("Job Warrior
     * of Light") each lost a whole selectable action, and 26-015H Fang's search dropped the
     * reduction sentence that follows it while still reporting as parsed.
     *
     * <p>{@code jobonly} is read <b>last</b> of the three arms, so "Job Knight Forward" and "Job
     * Warrior or Card Name Warrior" keep their more specific readings, and its Job group is pinned
     * end to end by a lookahead at " is reduced by &lt;digit&gt;" rather than left to run lazily —
     * this pattern scans with {@code find()}, and an unpinned tail would take the qualifier out of
     * the middle of a longer sentence.
     */
    static final Pattern COST_REDUCTION_THIS_TURN = Pattern.compile(
        "(?i)During\\s+this\\s+turn,\\s+the\\s+cost\\s+required\\s+to\\s+cast\\s+your\\s+next\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?:" +
            // Combined "Job X or Card Name Y" — captured with OR semantics in the modifier
            "Job\\s+(?<joborg>.+?)\\s+(?:and/)?or\\s+Card\\s+Name\\s+(?<cnameborg>\\S+)" +
            // Existing: optional job then card-name or type
            "|(?:Job\\s+(?<job>.+?)\\s+)?(?:Card\\s+Name\\s+(?<cardname>\\S+)|(?<type>Forwards?|Backups?|Monsters?|Characters?|Summons?|card))" +
            // Job with no type word — last, and pinned to the clause that follows it
            "|Job\\s+(?<jobonly>.+?)(?=\\s+is\\s+reduced\\s+by\\s+\\d)" +
        ")\\s+" +
        "is\\s+reduced\\s+by\\s+(?<amount>\\d+)" +
        "(?<floorone>\\s*\\(it\\s+cannot\\s+become\\s+0\\))?[.!]?"
    );
    /**
     * "During this turn, the cost required to cast your next [filter] can be paid with CP of any
     * Element." — 30-037H Aerith's "your next Category VII Character". The payment twin of
     * {@link #COST_REDUCTION_THIS_TURN}, with the same filter vocabulary and groups; anchored, so it
     * claims only the sentence on its own.
     */
    static final Pattern NEXT_CAST_ANY_ELEMENT_THIS_TURN = Pattern.compile(
        "(?i)^During\\s+this\\s+turn,\\s+the\\s+cost\\s+required\\s+to\\s+cast\\s+your\\s+next\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?:Job\\s+(?<job>.+?)\\s+)?" +
        "(?:Card\\s+Name\\s+(?<cardname>\\S+)|(?<type>Forwards?|Backups?|Monsters?|Characters?|Summons?|card))\\s+" +
        "can\\s+be\\s+paid\\s+with\\s+CP\\s+of\\s+any\\s+Element[.!]?\\s*$"
    );
    /**
     * Matches "The cost required to play your [filter] onto the field this turn is reduced by N
     * [(it cannot become 0)][.]" — applies to all matching plays this turn (not consumed on use).
     */
    static final Pattern PLAY_COST_REDUCTION_THIS_TURN = Pattern.compile(
        "(?i)The\\s+cost\\s+required\\s+to\\s+(?:play|cast)\\s+your\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?:Job\\s+(?<job>.+?)\\s+)?" +
        "(?:Card\\s+Name\\s+(?<cardname>\\S+)|(?<type>Forwards?|Backups?|Monsters?|Characters?))\\s+" +
        "(?:onto\\s+the\\s+field\\s+)?this\\s+turn\\s+is\\s+reduced\\s+by\\s+(?<amount>\\d+)" +
        "(?<floorone>\\s*\\(it\\s+cannot\\s+become\\s+0\\))?[.!]?"
    );

    // =========================================================================================
    // Break Zone and RFG: salvage and castable
    // =========================================================================================
    /**
     * Matches "Choose 1 Summon in your Break Zone. Add it to your hand. During this turn,
     * the cost required to cast your next Summon is reduced by N [(it cannot become 0)]."
     * <ul>
     *   <li>Group {@code amount}   — cost reduction</li>
     *   <li>Group {@code floorone} — present when "(it cannot become 0)" clause appears</li>
     * </ul>
     */
    static final Pattern CHOOSE_SUMMON_FROM_BZ_TO_HAND_WITH_COST_REDUCTION = Pattern.compile(
        "(?i)Choose\\s+1\\s+Summon\\s+in\\s+your\\s+Break\\s+Zone[.!]?\\s+" +
        "Add\\s+it\\s+to\\s+your\\s+hand[.!]?\\s+" +
        "During\\s+this\\s+turn,?\\s+the\\s+cost\\s+required\\s+to\\s+cast\\s+your\\s+next\\s+Summon\\s+" +
        "is\\s+reduced\\s+by\\s+(?<amount>\\d+)" +
        "(?<floorone>\\s*\\(it\\s+cannot\\s+become\\s+0\\))?[.!]?\\s*$"
    );
    /**
     * Matches "Choose N Summons in your Break Zone. Add 1 of them to your hand, and remove the rest from the game."
     * Group {@code total} — number of Summons to choose.
     */
    static final Pattern CHOOSE_N_SUMMONS_BZ_PICK_ONE_HAND_REST_RFG = Pattern.compile(
        "(?i)Choose\\s+(?<total>\\d+)\\s+Summons?\\s+in\\s+your\\s+Break\\s+Zone[.!]?\\s+" +
        "Add\\s+1\\s+of\\s+them\\s+to\\s+your\\s+hand[,.]?(?:\\s+and)?\\s+remove\\s+the\\s+rest\\s+from\\s+the\\s+game[.!]?\\s*$"
    );
    /**
     * Matches "Select 1 of your Card Name X removed from the game. Add it to your hand."
     * (Feral Chaos B-010, salvaging a Chaos it had exiled).
     * Group {@code name} — the card name to look for in the acting player's RFG zone.
     *
     * <p>Anchored whole rather than matched with {@code find()}: the tail on its own ("Add it to
     * your hand") is a followup several choose parsers claim, and only the head names the zone.
     */
    static final Pattern SELECT_NAMED_FROM_RFG_TO_HAND = Pattern.compile(
        "(?i)^(?:Select|Choose)\\s+1\\s+of\\s+your\\s+Card\\s+Name\\s+(?<name>.+?)\\s+" +
        "removed\\s+from\\s+the\\s+game[,.!]?\\s+Add\\s+it\\s+to\\s+your\\s+hand[.!]?\\s*$"
    );
    /**
     * Matches "Choose 1 [Element] Summon in your Break Zone. You can cast it at any time you
     * could normally cast it this turn. The cost required to cast it is reduced by N."
     * Used by abilities that "borrow" a Summon from the Break Zone for one extra cast.
     * <ul>
     *   <li>Group {@code element} — required element of the chosen Summon</li>
     *   <li>Group {@code amount}  — cost reduction applied to that Summon's next cast</li>
     * </ul>
     */
    static final Pattern CHOOSE_SUMMON_IN_BZ_CASTABLE = Pattern.compile(
        "(?i)Choose\\s+1\\s+(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Summon\\s+in\\s+your\\s+Break\\s+Zone[.!]?\\s+" +
        "You\\s+can\\s+cast\\s+it\\s+at\\s+any\\s+time\\s+you\\s+could\\s+normally\\s+cast\\s+it\\s+this\\s+turn[.!]?\\s+" +
        "The\\s+cost\\s+required\\s+to\\s+cast\\s+it\\s+is\\s+reduced\\s+by\\s+(?<amount>\\d+)[.!]?"
    );
    /**
     * Aemo 23-022R: "Your opponent removes all their hand from the game face down. Your opponent
     * can look at these removed cards at any time. At the end of the turn, your opponent adds them
     * back to their hand."
     *
     * <p>Anchored and matched whole. The three sentences are one effect -- the second says who may
     * look at what the first removed, the third gives back what the first took -- and each refers
     * to the one before it only as "these removed cards" and "them", neither of which the sentence
     * splitter reads as a backward reference. Left to that rule the last sentence resolves alone,
     * and "your opponent adds them back to their hand" with no antecedent is a removal that never
     * happens followed by a return of nothing.
     *
     * <p>No groups: the effect has no numbers in it. Every quantity it deals with -- how many cards
     * are removed, which ones come back -- is whatever the opponent's hand held when it resolved.
     *
     * <p>The middle sentence is required rather than optional. It is what makes the removal face
     * down mean anything, and admitting the text without it would claim a differently-worded card
     * that does not yet exist.
     */
    static final Pattern OPP_RFG_WHOLE_HAND_FACE_DOWN_RETURN_EOT = Pattern.compile(
        "(?i)^Your\\s+opponent\\s+removes\\s+all\\s+(?:of\\s+)?their\\s+hand\\s+from\\s+the\\s+game\\s+face\\s+down[.!]?\\s+" +
        "Your\\s+opponent\\s+can\\s+look\\s+at\\s+these\\s+removed\\s+cards\\s+at\\s+any\\s+time[.!]?\\s+" +
        "At\\s+the\\s+end\\s+of\\s+the\\s+turn,?\\s+your\\s+opponent\\s+adds\\s+them\\s+back\\s+to\\s+their\\s+hand[.!]?$"
    );
    /**
     * "Your opponent removes the top card of their deck from the game [face down]. You can [look at
     * it and/or] cast it as though you owned it at any time you could normally cast it. The cost for
     * casting it [is reduced by N and] can be paid using CP of any Element." (Lani 12-018H, Zidane 16-048H)
     */
    static final Pattern OPP_RFP_TOPDECK_CASTABLE = Pattern.compile(
        "(?is)your\\s+opponent\\s+removes\\s+the\\s+top\\s+card\\s+of\\s+their\\s+deck\\s+from\\s+the\\s+game(?:\\s+face\\s+down)?[.!]?\\s+" +
        "You\\s+can\\s+(?:look\\s+at\\s+it\\s+and/or\\s+)?cast\\s+it\\s+as\\s+though\\s+you\\s+owned\\s+it\\s+at\\s+any\\s+time\\s+you\\s+could\\s+normally\\s+cast\\s+it[.!]?" +
        "(?<cost>.*)$"
    );
    /**
     * "Choose 1 [Forward|Backup|Monster|Character] in your opponent's Break Zone. Remove it from the
     * game. [During this game,] you can cast it as though you owned it at any time you could normally
     * cast it." (Bel Dat 20-056H — Forward; Zidane 24-044H — Character)
     */
    static final Pattern CHOOSE_FROM_OPP_BZ_CASTABLE = Pattern.compile(
        "(?is)Choose\\s+1\\s+(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+in\\s+your\\s+opponent'?s\\s+Break\\s+Zone[.!]?\\s+" +
        "Remove\\s+it\\s+from\\s+the\\s+game[.!]?\\s+" +
        "(?:During\\s+this\\s+game,?\\s+)?[Yy]ou\\s+can\\s+cast\\s+it\\s+as\\s+though\\s+you\\s+owned\\s+it\\s+at\\s+any\\s+time\\s+you\\s+could\\s+normally\\s+cast\\s+it[.!]?"
    );
    /**
     * "Choose N Summon(s) [in|from] [your and/or your opponent's|either player's|your] Break Zone.
     * Remove it/them from the game. During this game, you can cast it/them [as though you owned
     * it/them ]at any time you could normally cast it/them ..." (Shantotto 23-067R; also the plain
     * "you can cast it at any time you could normally cast it" phrasing without "as though you owned it").
     */
    static final Pattern CHOOSE_SUMMONS_FROM_BZ_GAME = Pattern.compile(
        "(?is)[Cc]hoose\\s+(?<count>\\d+)\\s+Summons?\\s+(?:in|from)\\s+(?<scope>your\\s+and/or\\s+your\\s+opponent'?s|either\\s+player'?s|your\\s+opponent'?s|your)\\s+Break\\s+Zone[.!]?\\s+" +
        "Remove\\s+(?:it|them)\\s+from\\s+the\\s+game[.!]?\\s+" +
        "During\\s+this\\s+game,?\\s+you\\s+can\\s+cast\\s+(?:it|them)\\s+" +
        "(?:as\\s+though\\s+you\\s+owned\\s+(?:it|them)\\s+)?.*"
    );
    /**
     * "Choose N Summon(s) from [either player's|your and/or your opponent's|your] Break Zone. You can
     * cast it as though you owned it this turn. [If you cast it, remove that Summon from the game after
     * use instead of putting it in the Break Zone.]" (Krile 12-061L)
     */
    /**
     * The same effect as {@link #CHOOSE_SUMMONS_FROM_BZ_GAME} on the printings that leave the
     * duration unsaid — Man in Black 17-096H, whose reprint adds the "During this game," the
     * original omits. Both mean the same thing: the permission has no end, so it lasts the game.
     *
     * <p>End-anchored, where the explicit form ends in {@code .*}. That is the whole safeguard:
     * "at any time you could normally cast it <em>this turn</em>" is a different card's effect,
     * and only the anchor keeps this off it.
     */
    static final Pattern CHOOSE_SUMMONS_FROM_BZ_GAME_IMPLICIT = Pattern.compile(
        "(?is)[Cc]hoose\\s+(?<count>\\d+)\\s+Summons?\\s+(?:in|from)\\s+" +
        "(?<scope>your\\s+and/or\\s+your\\s+opponent'?s|either\\s+player'?s|your\\s+opponent'?s|your)" +
        "\\s+Break\\s+Zone[.!]?\\s+" +
        "Remove\\s+(?:it|them)\\s+from\\s+the\\s+game[.!]?\\s+" +
        "[Yy]ou\\s+can\\s+cast\\s+(?:it|them)\\s+" +
        "(?:as\\s+though\\s+you\\s+owned\\s+(?:it|them)\\s+)?" +
        "at\\s+any\\s+time\\s+you\\s+could\\s+normally\\s+cast\\s+(?:it|them)\\s*[.!]?$"
    );

    static final Pattern CHOOSE_SUMMONS_FROM_BZ_TURN = Pattern.compile(
        "(?is)[Cc]hoose\\s+(?<count>\\d+)\\s+Summons?\\s+from\\s+(?<scope>your\\s+and/or\\s+your\\s+opponent'?s|either\\s+player'?s|your\\s+opponent'?s|your)\\s+Break\\s+Zone[.!]?\\s+" +
        "You\\s+can\\s+cast\\s+(?:it|them)\\s+as\\s+though\\s+you\\s+owned\\s+(?:it|them)\\s+this\\s+turn[.!]?" +
        "(?<rfg>.*)$"
    );
    /**
     * "During this turn, if your next Summon of cost N or less cast from your hand is put into the
     * Break Zone, remove it from the game instead. Then, cast it again without paying the cost."
     * — 19-127L Relm's second option, the only printing of this shape.
     *
     * <p>A replacement armed against a cast that has not happened yet, which is what separates it
     * from every other member of the "remove that Summon from the game after use" family: those
     * name a card already sitting in a Break Zone.
     */
    static final Pattern ARM_NEXT_SUMMON_RECAST = Pattern.compile(
        "(?is)^\\s*During\\s+this\\s+turn,\\s+if\\s+your\\s+next\\s+Summon\\s+of\\s+cost\\s+" +
        "(?<cost>\\d+)\\s+or\\s+less\\s+cast\\s+from\\s+your\\s+hand\\s+is\\s+put\\s+into\\s+the\\s+" +
        "Break\\s+Zone,\\s+remove\\s+it\\s+from\\s+the\\s+game\\s+instead[.!]?\\s+" +
        "Then,?\\s+cast\\s+it\\s+again\\s+without\\s+paying\\s+the\\s+cost[.!]?\\s*$"
    );

    /**
     * "Choose 1 [&lt;Element&gt;] Summon of cost N or less [other than &lt;Element&gt; or
     * &lt;Element&gt;] in your[ opponent's] Break Zone. [You may ]cast it [as though you owned it]
     * without paying the cost. [If you cast it,|If you do so,] remove that Summon from the game
     * after use instead of putting it in the Break Zone." — 9-103R Iedolas and 29-033L Terra from
     * their own zone, 22-048H Nanaa Mihgo from the opponent's, 19-057L Kefka and 11-093H Man in
     * Black with the permissive wording.
     *
     * <p>Five optional pieces separate the printings, and three of them mean something. Terra's
     * Element exclusion and Man in Black's positive Element filter each narrow what may be picked,
     * and group {@code may} is there when the player may leave the chosen Summon uncast.
     * The "If you cast it," / "If you do so," hedge on the removal does not — the removal has
     * something to act on only if the Summon was cast — and neither does Nanaa's "as though you
     * owned it", which is what borrowing a card already means here; those two are matched and
     * discarded rather than given branches of their own.
     *
     * <p>Left unmatched, "You may cast it" would drop Kefka and Man in Black out of this pattern and
     * into the generic when-you-do-so sequence, which splits at "If you …", resolves the choose with
     * nothing cast, and hands the removal sentence to the remove-a-named-card parser — hunting the
     * field for a card literally called "that Summon".
     *
     * <p>Group {@code zone} decides which Break Zone is offered; a Summon taken from the opponent's is
     * theirs to lose.
     *
     * <p>Anchored to the start of the effect. Admitting the opponent's zone put this wording
     * inside 22-048H Nanaa Mihgo's own quoted options, and unanchored it claimed her whole
     * select-1-of-2 ability out from under {@code SelectFollowingActions} — the parser runs
     * earlier in the chain. Each option is parsed on its own once the selection has been made,
     * and reaches this pattern then, at the start of its own text.
     */
    static final Pattern CHOOSE_SUMMON_IN_BZ_MAX_COST_FREE_CAST_RFG = Pattern.compile(
        "(?is)^\\s*Choose\\s+1\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "Summon\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+less\\s+" +
        "(?:other\\s+than\\s+(?<exclude>(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
        "(?:\\s+(?:or|and)\\s+(?:Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark))*)\\s+)?" +
        "in\\s+(?<zone>your\\s+opponent'?s|your)\\s+Break\\s+Zone[.!]?\\s+" +
        "(?<may>You\\s+may\\s+)?Cast\\s+it\\s+(?:as\\s+though\\s+you\\s+owned\\s+it\\s+)?" +
        "without\\s+paying\\s+the\\s+cost[.!]?\\s+" +
        "(?:If\\s+you\\s+(?:cast\\s+it|do\\s+so),\\s+)?" +
        "[Rr]emove\\s+that\\s+Summon\\s+from\\s+the\\s+game\\s+after\\s+use\\s+instead\\s+of\\s+" +
        "putting\\s+it\\s+in\\s+the\\s+Break\\s+Zone[.!]?"
    );
    /**
     * 13-110H Unei: "Choose N Summons, each with a different cost, in your Break Zone. Your opponent
     * selects 1 Summon among them. You may cast the other Summon without paying the cost. If you
     * cast it, remove that Summon from the game after use instead of putting it in the Break Zone."
     *
     * <p>Matched as one whole rather than four sentences because it is one decision made by two
     * players, the same reason Kefka 15-071H's divide-and-select is: the choose only means anything
     * alongside the selection that answers it, and the permission only means anything alongside
     * both. Split, its first sentence reaches the generic choose chain, where "choose 2 Summons …
     * in your Break Zone" is a plain Break Zone choose and the opponent's half is dropped — which
     * is how this ability was being reported as {@code ChooseCharacter} with the tail read as a
     * bare "remove from the game".
     *
     * <p>Anchored end to end. Every clause here has a generic reading elsewhere in the chain, so a
     * partial match is exactly the failure the anchoring is for.
     *
     * <p>Group {@code count} — how many Summons the ability user puts up.
     */
    static final Pattern CHOOSE_SUMMONS_DIFF_COST_OPP_SELECTS_OTHER_FREE_CAST = Pattern.compile(
        "(?is)^\\s*Choose\\s+(?<count>\\d+)\\s+Summons,?\\s+each\\s+with\\s+a\\s+different\\s+cost,?\\s+" +
        "in\\s+your\\s+Break\\s+Zone[.!]?\\s+" +
        "Your\\s+opponent\\s+selects\\s+1\\s+Summon\\s+among\\s+them[.!]?\\s+" +
        "You\\s+may\\s+cast\\s+the\\s+other\\s+Summon\\s+without\\s+paying\\s+the\\s+cost[.!]?\\s+" +
        "(?:If\\s+you\\s+cast\\s+it,\\s+)?" +
        "[Rr]emove\\s+that\\s+Summon\\s+from\\s+the\\s+game\\s+after\\s+use\\s+instead\\s+of\\s+" +
        "putting\\s+it\\s+in(?:to)?\\s+the\\s+Break\\s+Zone[.!]?\\s*$"
    );
    /**
     * 23-124L Eiko: "[You may ]search for 1 [Element] Summon [of cost N or less] and remove it from
     * the game. You can cast it without paying the cost this turn."
     *
     * <p>Read as one sentence pair because the permission names the card the search just found, and
     * nothing else in the text says which card that is. Left to the sentence splitter the search
     * resolves alone through {@code tryParseSearchDeck} — a Summon removed from the game and no way
     * to cast it, which is the whole card thrown away and the strictly weaker half kept.
     *
     * <p>Anchored end to end, and the optional "You may" is inside the anchor rather than left to
     * {@link #YOU_MAY_IMMEDIATELY_BEFORE}: the search and the permission are one effect here, so
     * there is no earlier clause a stray "you may" could belong to.
     *
     * <p>Groups: {@code may} — present when the search is optional; {@code element} — optional
     * Element filter; {@code cost} — optional cost ceiling.
     */
    static final Pattern SEARCH_SUMMON_RFG_FREE_CAST_THIS_TURN = Pattern.compile(
        "(?is)^\\s*(?<may>You\\s+may\\s+)?search\\s+for\\s+1\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?Summon" +
        "(?:\\s+(?:of\\s+cost|with\\s+a\\s+cost\\s+of)\\s+(?<cost>\\d+)\\s+or\\s+less)?" +
        "\\s+and\\s+remove\\s+it\\s+from\\s+the\\s+game[.!]?\\s+" +
        "You\\s+can\\s+cast\\s+it\\s+without\\s+paying\\s+(?:its|the)\\s+cost\\s+this\\s+turn[.!]?\\s*$"
    );
    /**
     * 22-110L Citra's payoff: "search for 1 [Element] Summon [of cost N or less] and remove it from
     * the game. Then, cast it without paying the cost."
     *
     * <p>One clause away from {@link #SEARCH_SUMMON_RFG_FREE_CAST_THIS_TURN} — Eiko's "You can cast
     * it … this turn" is a permission, this is an instruction — which is why both are anchored end
     * to end rather than sharing a pattern with an optional tail.
     *
     * <p>Not routed through {@link #SEARCH_DECK_PATTERN}: that pattern's destination alternation
     * has no "remove it from the game" arm, and adding one would hand it the half-dozen printings
     * that already have dedicated parsers for the sentence that follows their removal.
     *
     * <p>Groups: {@code element} — optional Element filter; {@code cost} — optional cost ceiling.
     */
    static final Pattern SEARCH_SUMMON_RFG_THEN_CAST_FREE = Pattern.compile(
        "(?is)^\\s*search\\s+for\\s+1\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?Summon" +
        "(?:\\s+(?:of\\s+cost|with\\s+a\\s+cost\\s+of)\\s+(?<cost>\\d+)\\s+or\\s+less)?" +
        "\\s+and\\s+remove\\s+it\\s+from\\s+the\\s+game[.!]?\\s+" +
        "Then,?\\s+cast\\s+it\\s+without\\s+paying\\s+(?:its|the)\\s+cost[.!]?\\s*$"
    );
    /**
     * 22-110L Citra and 22-111L Raegen: "Choose N cards in your Break Zone. Remove them from the
     * game. If &lt;something about the Elements of what was removed&gt;, &lt;payoff&gt;."
     *
     * <p>Matched as one whole because the condition asks about the removal in front of it and the
     * payoff is worth nothing without the condition. Split at the full stops, the two printings
     * came apart the same way and to the same effect: the choose-and-remove resolved on its own and
     * the payoff was claimed by the generic chain <em>ungated</em> — Raegen played a free Forward
     * onto the field whatever he had removed, which is strictly stronger than the card.
     *
     * <p>Both conditions are read off the cards this effect actually removed, which is why they
     * cannot be phrased as a filter on the choice: the player picks freely and finds out
     * afterwards whether they built the set the card wanted.
     *
     * <p>Groups: {@code count} — how many cards go; exactly one of {@code same} ("all … of the same
     * Element") and {@code distinct} ("N or more different Elements"); {@code payoff} — the guarded
     * effect, parsed on its own through the ordinary chain.
     */
    static final Pattern CHOOSE_BZ_CARDS_RFG_ELEMENT_GATE = Pattern.compile(
        "(?is)^\\s*Choose\\s+(?<count>\\d+)\\s+cards?\\s+in\\s+your\\s+Break\\s+Zone[.!]?\\s+" +
        "Remove\\s+them\\s+from\\s+the\\s+game[.!]?\\s+" +
        "If\\s+(?:all\\s+the\\s+cards\\s+removed\\s+by\\s+this\\s+effect\\s+are\\s+of\\s+the\\s+" +
                "(?<same>same)\\s+Element" +
            "|there\\s+are\\s+(?<distinct>\\d+)\\s+or\\s+more\\s+different\\s+Elements\\s+among\\s+" +
                "(?:the\\s+)?cards\\s+removed\\s+by\\s+this\\s+effect" +
        "),\\s*(?<payoff>\\S.*?)\\s*$"
    );
    /**
     * "Choose 1 Forward with N power or less and up to 1 Forward in your opponent's Break Zone.
     * Remove them from the game."
     */
    static final Pattern CHOOSE_FWD_POWER_LE_AND_OPT_OPP_BZ_FWD_RFP = Pattern.compile(
        "(?i)Choose\\s+1\\s+Forward\\s+with\\s+(?<power>\\d+)\\s+power\\s+or\\s+less" +
        "\\s+and\\s+up\\s+to\\s+1\\s+Forward\\s+in\\s+your\\s+opponent(?:'s)?\\s+Break\\s+Zone[.!]?\\s+" +
        "Remove\\s+them\\s+from\\s+(?:the\\s+)?game[.!]?"
    );
    /**
     * Matches "Choose up to 1 [type] in your Break Zone and up to 1 [type] in your Break Zone.
     * Add them to your hand." — 17-071R Dorando.
     *
     * <p>Two allowances, not one shared pool: "up to 1 Forward <b>and</b> up to 1 Backup" is a
     * Forward's worth and a Backup's worth, and the choose chain has nowhere to say that. Its zone
     * group switches a selection between the field and a Break Zone rather than spanning two pools
     * inside one — the same limit that keeps {@code tryParseChooseOppFwdsOrOwnBzFwdsRfg} off it —
     * so the chain read the first allowance, left the second as an unread followup and added only
     * the Forward.
     *
     * <p>Both halves state "in your Break Zone" in full, and the pattern requires that rather than
     * letting the second inherit from the first: a printing that named a different zone for the
     * second half would be describing a different choice.
     *
     * <p>Groups: {@code type1}, {@code type2} — the two card types, in printed order.
     */
    static final Pattern CHOOSE_UP_TO_1_EACH_IN_OWN_BZ_TO_HAND = Pattern.compile(
        "(?is)^\\s*Choose\\s+up\\s+to\\s+1\\s+(?<type1>Forward|Backup|Monster)\\s+" +
        "in\\s+your\\s+Break\\s+Zone\\s+and\\s+up\\s+to\\s+1\\s+(?<type2>Forward|Backup|Monster)\\s+" +
        "in\\s+your\\s+Break\\s+Zone[.!]?\\s+" +
        "Add\\s+them\\s+to\\s+your\\s+hand[.!]?\\s*$"
    );
    /** Matches "Take 1 more turn after this one. At the end of that turn, you lose the game." */
    static final Pattern EXTRA_TURN_THEN_LOSE = Pattern.compile(
        "(?i)Take\\s+1\\s+more\\s+turn\\s+after\\s+this\\s+one[.!]?\\s+" +
        "At\\s+the\\s+end\\s+of\\s+that\\s+turn,\\s+you\\s+lose\\s+the\\s+game[.!]?"
    );

    // =========================================================================================
    // Monsters becoming Forwards
    // =========================================================================================
    /**
     * Matches "Until the end of the turn, all the Monsters you control also become Forwards with N power."
     * Group {@code power} captures the power value.
     */
    static final Pattern ALL_MONSTERS_BECOME_FORWARDS_UNTIL_EOT_PATTERN = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,?\\s+" +
        "all\\s+(?:the\\s+)?Monsters?\\s+you\\s+control\\s+also\\s+become\\s+Forwards?\\s+with\\s+(?<power>\\d+)\\s+power[.!]?"
    );
    /**
     * Matches "Until the end of the turn, [CardName] also becomes a Forward with N power[ and
     * &lt;keywords&gt;]." Used for action abilities on Monsters. Group {@code power} captures the power
     * value and {@code traits} the keywords it comes with (16-010H Djinn, 4-088C Bangaa Thief).
     */
    static final Pattern BECOME_FORWARD_UNTIL_EOT_PATTERN = Pattern.compile(
        "(?i)^Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+.+?\\s+also\\s+becomes?\\s+a\\s+Forward\\s+with\\s+(?<power>\\d+)\\s+power" +
        "(?:\\s+and\\s+(?<traits>(?:Haste|First\\s+Strike|Brave)(?:(?:,|,?\\s+and)\\s+(?:Haste|First\\s+Strike|Brave))*))?"
    );
    /**
     * The rider a Monster is handed along with its Forward body: "…also becomes a Forward with N
     * power and "&lt;clause&gt;"." — Flowering Cactoid 28-068R's targeting shield, Koboldroid Yin
     * 4-057R's and Deathgaze 5-063H's block restrictions, Ozma 5-124H's damage nullifier.
     *
     * <p>{@link #BECOME_FORWARD_UNTIL_EOT_PATTERN} ends at the power and scans with {@code find()},
     * so every one of these read as a bare promotion and the quoted half was dropped in silence.
     * That is a weaker card than the printed one rather than a stronger one, which is why the
     * promotion still stands when the clause cannot be read — losing the rider costs less than
     * losing the body the ability exists to grant.
     *
     * <p>The clause itself is not interpreted here. It is handed to
     * {@link ActionResolver#grantedSelfFieldAbilityEffect}, the same dispatcher the two other
     * until-the-turn-ends self-grants use, so a wording that one learns to read is read here too
     * and the vocabulary stays in one place.
     *
     * <p>{@code tail} is the whole run of clauses, not one: 25-048R The Mandragoras hands over two,
     * joined by a comma ("…5000 power, "…" and "…""). A repeated group keeps only its last match,
     * so the run is captured whole and split by {@link ActionResolver#becomeForwardRiderGrant},
     * which requires every clause in it to be readable before applying any — one of a pair applied
     * and the other lost is worse than reading neither.
     *
     * <p>Each clause must follow its separator immediately. A printing that puts a keyword in the
     * run ("…7000 power, Haste and "…"") matches nothing here and keeps the bare promotion, which
     * is the same fail-open the rest of this family takes.
     */
    static final Pattern BECOME_FORWARD_AND_QUOTED_CLAUSE = Pattern.compile(
        "(?i)also\\s+becomes?\\s+a\\s+Forward\\s+with\\s+\\d+\\s+power" +
        // The group wraps the repetition; it must not BE the repetition. Written
        // "(?<tail>…)+" the capture keeps only its last round, which quietly reduced The
        // Mandragoras' pair to whichever clause came second.
        "(?<tail>(?:(?:\\s*,|\\s+and)\\s+\"[^\"]+\")+)",
        Pattern.DOTALL
    );
    /** One quoted clause inside a {@link #BECOME_FORWARD_AND_QUOTED_CLAUSE} run. */
    static final Pattern QUOTED_CLAUSE = Pattern.compile("\"([^\"]+)\"");
    /**
     * A clause quoted inside a quoted clause, which prints in single quotation marks: 16-079H Hades
     * grants "When Hades attacks, choose 1 Forward opponent controls. It gains 'When this Forward is
     * dealt damage, break this Forward.' until the end of the turn." Opens after a space on a capital
     * and closes before a space or the end, with no apostrophe inside, so a possessive ("owner's",
     * "owners' hands") is never read as one. Group {@code body}.
     */
    static final Pattern NESTED_QUOTED_CLAUSE = Pattern.compile("(?<=\\s)'(?<body>[A-Z][^']*)'(?=\\s|$)");
    /**
     * Extended form: "…becomes a Forward with N power and "Put [name] into the Break Zone: [effect]"."
     * Groups: {@code power}, {@code bzName}, {@code bzEffect}.
     */
    static final Pattern BECOME_FORWARD_AND_BZ_ACTION = Pattern.compile(
        "(?i)^Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+.+?\\s+also\\s+becomes?\\s+a\\s+Forward\\s+with\\s+(?<power>\\d+)\\s+power" +
        "\\s+and\\s+\"Put\\s+(?<bzName>.+?)\\s+into\\s+the\\s+Break\\s+Zone:\\s+(?<bzEffect>[^\"]+?)\"\\s*[.!]?",
        Pattern.DOTALL
    );
    /**
     * Extended form: "…becomes a Forward with N power and "When [name] blocks[ or is blocked],
     * [effect]"."
     *
     * <p>Group {@code isblocked} is non-null for the longer spelling, and the parser needs it: the
     * two halves are fired from different places, so a grant registered only as "blocks" never
     * reaches a Malboro that attacked and was blocked.
     *
     * <p>The subject may not run through "attacks or": 18-089H Echidna's "When Echidna attacks or
     * blocks" is a trigger of both events, and read here it lost its attack half. It is left to
     * the rider, which grants it whole.
     *
     * <p>Groups: {@code power}, {@code isblocked}, {@code blockEffect}.
     */
    static final Pattern BECOME_FORWARD_AND_BLOCK_TRIGGER = Pattern.compile(
        "(?i)^Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+.+?\\s+also\\s+becomes?\\s+a\\s+Forward\\s+with\\s+(?<power>\\d+)\\s+power" +
        "\\s+and\\s+\"(?<clause>When\\s+(?:(?!\\battacks?\\s+or\\b)[^\"])+?\\s+blocks?(?<isblocked>\\s+or\\s+is\\s+blocked)?\\s*,\\s+(?<blockEffect>[^\"]+?))\"\\s*[.!]?",
        Pattern.DOTALL
    );
    /**
     * Matches "If the CP paid to cast [Name] was only produced by Backups, [also] draw N card(s)."
     * Group {@code count} — number of cards to draw.
     */
    static final Pattern BACKUP_CP_DRAW = Pattern.compile(
        "(?i)If\\s+the\\s+CP\\s+paid\\s+to\\s+cast\\s+.+?\\s+was\\s+only\\s+produced\\s+by\\s+Backups?," +
        "\\s+(?:also\\s+)?draw\\s+(?<count>\\d+)\\s+cards?[.!]?"
    );

    // =========================================================================================
    // Conditional gates
    // =========================================================================================
    /**
     * Matches "If your opponent has [no | N cards or less] cards in his/her hand, [effect][ instead][.!]?"
     * <ul>
     *   <li>{@code n}       — numeric threshold; absent when the condition is "no cards" (threshold = 0)</li>
     *   <li>{@code effect}  — the conditional inner effect text</li>
     *   <li>{@code instead} — present when "instead" immediately follows the effect</li>
     * </ul>
     */
    static final Pattern OPPONENT_HAND_CONDITION_PATTERN = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+has\\s+" +
        // Each branch carries its own trailing noun: the "no" branch ("no cards in their hand")
        // needs it, while "N cards or less" already consumes one "cards" and the real card wording
        // ("2 cards or less in their hand") runs straight into "in" with no second "cards".
        "(?:no\\s+cards?|(?<n>\\d+)\\s+cards?\\s+or\\s+less)\\s+in\\s+" +
        "(?:his/her|his|her|their)\\s+hand,?\\s*" +
        "(?<effect>.+?)" +
        "(?<instead>\\s+instead)?[.!]?$"
    );
    /**
     * Matches "If your opponent has N cards or more in their hand, [effect]." — or "N or more
     * cards", as 17-029L Xezat prints it.
     * Fires the inner effect only when the opponent's hand meets the minimum threshold.
     * Groups: {@code n} — minimum hand size; {@code effect} — the conditional effect text.
     */
    static final Pattern OPPONENT_HAND_MIN_CONDITION_PATTERN = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+has\\s+(?<n>\\d+)\\s+(?:cards?\\s+or\\s+more|or\\s+more\\s+cards?)\\s+in\\s+" +
        "(?:his/her|his|her|their)\\s+hand,?\\s*" +
        "(?<effect>.+?)\\s*[.!]?$"
    );
    /**
     * Matches a two-clause hand condition used as a Choose followup:
     * "If your opponent has N cards or less …, [action1]. If your opponent has no cards …, [action2] instead."
     * <ul>
     *   <li>{@code n}       — upper threshold for the relaxed condition</li>
     *   <li>{@code effect1} — action applied when 0 &lt; handSize ≤ N</li>
     *   <li>{@code effect2} — action applied when handSize == 0 (overrides effect1)</li>
     * </ul>
     */
    static final Pattern OPPONENT_HAND_DOUBLE_CONDITION_PATTERN = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+has\\s+(?<n>\\d+)\\s+cards?\\s+or\\s+less\\s+cards?\\s+in\\s+" +
        "(?:his/her|his|her|their)\\s+hand,?\\s*(?<effect1>.+?)[.!]\\s+" +
        "If\\s+your\\s+opponent\\s+has\\s+no\\s+cards?\\s+in\\s+" +
        "(?:his/her|his|her|their)\\s+hand,?\\s*(?<effect2>.+?)\\s+instead[.!]?$"
    );
    /**
     * Matches "If your opponent controls N or more Forwards, deal it/them X damage[.!]?"
     * as a choose-character followup or standalone conditional effect.
     * <ul>
     *   <li>{@code count}  — minimum number of opponent Forwards required</li>
     *   <li>{@code amount} — damage to deal when the condition is met</li>
     * </ul>
     */
    static final Pattern FOLLOWUP_IF_OPPONENT_CONTROLS_FORWARDS_DAMAGE = Pattern.compile(
        "(?i)^If\\s+your\\s+opponent\\s+controls\\s+(?<count>\\d+)\\s+or\\s+more\\s+Forwards?,\\s+" +
        "deal\\s+(?:it|them)\\s+(?<amount>\\d+)\\s+damage[.!]?$"
    );
    /** The card-type words a "you control N or more …" qualifier can end with. */
    private static final String SELF_CONTROLS_TYPES = "Forwards?|Backups?|Monsters?|Characters?|Summons?";
    /**
     * Where a Job, Category or Card Name phrase inside that qualifier stops: at a type word, at
     * the "and/or Card Name" that joins it to a second pool, at an "other than" exclusion, or at
     * the comma that ends the qualifier. Without it a lazy name group runs to the comma and takes
     * the type word with it ("Job Class Zero Cadet Forwards"), and a greedy one takes the effect.
     */
    private static final String SELF_CONTROLS_PHRASE_END =
        "(?=\\s+(?:" + SELF_CONTROLS_TYPES + ")\\b" +
        "|\\s+(?:and/)?or\\s+Card\\s+Name\\b" +
        "|\\s+other\\s+than\\b" +
        "|\\s*,)";
    /**
     * The qualifier shared by the two "If you control N or more …" followup gates below:
     * an optional Element, an optional "Category X", an optional "Job Y" — optionally united
     * with "and/or Card Name Z" — an optional type word, and an optional "other than &lt;name&gt;"
     * exclusion. Groups {@code count}, {@code element}, {@code category}, {@code job},
     * {@code cardname}, {@code type}, {@code excl}.
     *
     * <p>Every part but the count is optional because the printings vary: "5 or more Category MBM
     * Characters" (28-088H Balthier) names a Category and a type, "2 or more Job Knight" (22-092C
     * Agrias) names a Job and no type, "4 or more Card Name Red Mage" (3-001C) names neither.
     * Reading what survives — and declining what the counting primitives cannot express — is
     * {@link ActionResolver#selfControlsGate}'s job, not the pattern's.
     */
    private static final String SELF_CONTROLS_QUALIFIER =
        "(?<count>\\d+)\\s+or\\s+more\\s+" +
        "(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?:Category\\s+(?<category>Crystal\\s+Hunt|\\S+)" + SELF_CONTROLS_PHRASE_END + "\\s*)?" +
        "(?:Job\\s+(?<job>.+?)" + SELF_CONTROLS_PHRASE_END + "\\s*)?" +
        "(?:(?:and/)?or\\s+)?" +
        "(?:Card\\s+Name\\s+(?<cardname>.+?)" + SELF_CONTROLS_PHRASE_END + "\\s*)?" +
        "(?:(?<type>" + SELF_CONTROLS_TYPES + ")\\s*)?" +
        // "5 or more Fire Backups and/or Earth Backups" (27-114R) — a second Element over the same
        // type word. Read as one pool rather than two counts: the filter becomes "Fire|Earth",
        // which effectiveContainsElement already takes, so a Fire/Earth Backup is counted once.
        "(?:(?:and/)?or\\s+(?<element2>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+" +
            "(?:" + SELF_CONTROLS_TYPES + ")\\s*)?" +
        "(?:other\\s+than\\s+(?<excl>[^,]+?)\\s*)?";
    /**
     * Matches "If you control N or more &lt;qualifier&gt;, deal it/them X damage[.!]?"
     * as a choose-character followup, where the qualifier is
     * {@linkplain #SELF_CONTROLS_QUALIFIER the shared one} — so the Category, Job and Card Name
     * spellings count here exactly as they do in the general
     * {@link #FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_ACTION} form. Group {@code amount} is the
     * damage dealt when the condition holds.
     *
     * <p>This branch exists because {@code parseTargetAction} does not read plain damage, so the
     * general form cannot cover "deal it 9000 damage" (26-063R Azeyma, 25-066L Cloud, 21-011H).
     */
    static final Pattern FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_DAMAGE = Pattern.compile(
        "(?i)^If\\s+you\\s+control\\s+" + SELF_CONTROLS_QUALIFIER +
        ",?\\s*deal\\s+(?:it|them)\\s+(?<amount>\\d+)\\s+damage[.!]?$"
    );
    /**
     * The general form of {@link #FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_DAMAGE}: the same
     * "If you control N or more [Element] [Type]" gate in front of any target action rather than
     * only "deal it X damage" — e.g. Cocytus 8-031R's "choose up to 2 Forwards. If you control 4
     * or more Ice Characters, Freeze them."  The condition gates the <em>action</em>, not the
     * choosing: the targets are picked either way.
     * <p>{@code action} is handed to {@link #parseTargetAction}, so this only takes effect for
     * actions that machinery recognises; anything else falls through to the handlers below.
     *
     * <p>The qualifier also takes a Category or a Job in place of — or ahead of — the Element:
     * "5 or more Category MBM Characters" (28-088H Balthier), "2 or more Job Knight" (22-092C
     * Agrias). Those spell the same gate and were the pattern's blind spot: it read only an
     * Element there, so the sentence fell through to the plain action handlers below, which
     * {@code find()} their verb and ran the action with no condition at all. Balthier granted
     * Haste unconditionally; 23-037R Lightning dulled, 8-143S Cloud broke and 22-092C Agrias
     * bounced on the same mechanism.
     *
     * <p>The type word is optional once a Category or Job is present, because "2 or more Job
     * Knight" prints no type — and Job is a Character attribute, so absent means Characters.
     * The comma before {@code action} is <em>required</em>, which is what keeps the now-optional
     * type from letting the qualifier end mid-phrase: "3 or more Characters of cost 2 or less,
     * General Leo gains +2000 power" and "5 or more Fire Backups and/or Earth Backups, break it"
     * both used to match with the leftover words swept into {@code action}, where a find()-based
     * handler picked the verb back out of them.
     *
     * <p>The qualifier is {@linkplain #SELF_CONTROLS_QUALIFIER the shared one}; reading it is
     * {@link ActionResolver#selfControlsGate}'s job, not the pattern's.
     */
    /**
     * "If &lt;condition&gt;, " opening a choose followup — the clause the general state gate in
     * {@code ActionResolverChoose} strips off. Group {@code cond} is handed to
     * {@link ActionResolver#parseDamageInsteadCondition}, which decides whether it is a condition
     * at all; the comma ends it, as no condition that reader accepts contains one.
     */
    static final Pattern FOLLOWUP_IF_STATE_CONDITION_CLAUSE = Pattern.compile(
        "(?i)If\\s+(?<cond>[^,]+?),\\s*"
    );
    /**
     * "all the cards put into the Break Zone are of Fire Element" (18-009H Tidus, 22-005R Ignacio),
     * read by {@link ActionResolver#parseDamageInsteadCondition}. Group {@code element}.
     */
    static final Pattern MILLED_ALL_OF_ELEMENT_CONDITION = Pattern.compile(
        "(?i)all\\s+the\\s+cards\\s+put\\s+into\\s+the\\s+Break\\s+Zone\\s+are\\s+of\\s+"
        + "(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+Element"
    );
    /**
     * A Choose followup whose last sentence is a gated addition to the chosen card: "&lt;head&gt;.
     * If &lt;condition&gt;, it also &lt;action&gt;." — 9-017C Belias, where a draw sits between
     * the grant and the gate. Groups: {@code head}, {@code cond}, {@code action}.
     */
    static final Pattern FOLLOWUP_TRAILING_STATE_GATED_ALSO = Pattern.compile(
        "(?is)^(?<head>.+?[.!])\\s+If\\s+(?<cond>[^,.]+),\\s+it\\s+also\\s+(?<action>[^.\"]+)[.!]?\\s*$"
    );

    static final Pattern FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_ACTION = Pattern.compile(
        "(?i)^If\\s+you\\s+control\\s+" + SELF_CONTROLS_QUALIFIER +
        ",\\s*(?<action>.+?)[.!]?$"
    );
    /**
     * The distinct-Element sibling of {@link #FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_ACTION}:
     * a gate on how many Elements a pool spans rather than how many cards it holds.
     *
     * <p>Two printings, one in each pool the wording reaches. 23-047H Tyro counts the field —
     * "If there are exactly 3 different Elements among the Backups you control, add it to your
     * hand" — and 14-023L Gilgamesh (FFBE) counts a Break Zone: "If you have 5 or more different
     * Elements among cards in your Break Zone, dull it and Freeze it." Both were being claimed by
     * the plain followup handlers, which find their verb anywhere in the sentence, so Tyro added
     * the card and Gilgamesh dulled and froze whatever the spread actually was.
     *
     * <p>Group {@code bz} is non-null for the Break Zone reading, where no type word is printed
     * and none is meant — a Summon in the Break Zone is as much an Element seen as a Forward is.
     *
     * <p>{@code exactly} decides the comparator, and the two readings are not interchangeable:
     * Tyro asks for three and a fourth Element takes the effect away again, which is the whole
     * point of that wording. {@code mine} and {@code minm} carry the count of whichever branch
     * matched, a named group not being spellable twice in one pattern — the same arrangement
     * {@link #IF_N_DIFF_ELEMENTS_AMONG} makes for the standalone form of this condition.
     */
    static final Pattern FOLLOWUP_IF_DISTINCT_ELEMENTS_ACTION = Pattern.compile(
        "(?i)^If\\s+(?:there\\s+are|you\\s+have)\\s+" +
        "(?:(?<exactly>exactly)\\s+(?<mine>\\d+)|(?<minm>\\d+)\\s+or\\s+more)" +
        "\\s+different\\s+Elements?\\s+among\\s+" +
        "(?:(?<bz>cards\\s+in\\s+your\\s+Break\\s+Zone)" +
        "|(?:the\\s+)?(?<type>Forwards?|Backups?|Monsters?|Characters?)\\s+you\\s+control)" +
        ",\\s*(?<action>.+?)[.!]?$"
    );
    /**
     * The bare openings of the two gates above, with no interest in what follows them.
     *
     * <p>Used as a fail-closed stop, not as a parser: a followup that opens this way and was
     * claimed by neither must not carry on down the plain action handlers, every one of which
     * finds its verb with {@code find()} and would apply the action with the condition dropped.
     */
    static final Pattern FOLLOWUP_IF_SELF_CONTROLS_GATE = Pattern.compile(
        "(?i)^\\s*If\\s+(?:you\\s+control\\s+\\d+\\s+or\\s+more" +
        "|(?:there\\s+are|you\\s+have)\\s+(?:exactly\\s+)?\\d+(?:\\s+or\\s+more)?\\s+different\\s+Elements?)\\b"
    );
    // =========================================================================================
    // Whole-sentence forms of four followup verbs, for parseTargetAction
    // =========================================================================================
    // The choose chain reads these four with find(), which is right there: they arrive as one
    // clause of a longer followup. parseTargetAction is handed a gate's <action> group, which is
    // a complete clause already, and its other callers hand it arbitrary text — so these are
    // anchored end to end. An unanchored copy here could take "remove it from the game" out of a
    // longer sentence for a caller that had no business claiming it, which is the same fail-open
    // move the gate above exists to stop.
    /** "Remove it/them from the game[, and draw N cards]." — the draw is 19-116C Paine's. */
    static final Pattern TARGET_ACTION_REMOVE_FROM_GAME = Pattern.compile(
        "(?i)^remove\\s+(?:it|them)\\s+from\\s+(?:the\\s+)?game" +
        "(?:\\s+and\\s+draw\\s+(?<draw>\\d+)\\s+cards?)?[.!]?$"
    );
    /** "Add it/them to your hand." — 24-124H The Ur-Dragon King. */
    static final Pattern TARGET_ACTION_ADD_TO_HAND = Pattern.compile(
        "(?i)^add\\s+(?:it|them)\\s+to\\s+your\\s+hand[.!]?$"
    );
    /** "Put it/them at the bottom of its/their owner's deck." — 17-108C Andoria. */
    static final Pattern TARGET_ACTION_PUT_BOTTOM_OF_OWNERS_DECK = Pattern.compile(
        "(?i)^put\\s+(?:it|them)\\s+at\\s+the\\s+bottom\\s+of\\s+(?:its|their)\\s+owner'?s?'?\\s+deck" +
        "(?:\\s+in\\s+any\\s+order)?[.!]?$"
    );
    /** "Put it/them on top of its/their owner's deck." — 21-106H Jed. */
    static final Pattern TARGET_ACTION_PUT_TOP_OF_OWNERS_DECK = Pattern.compile(
        "(?i)^put\\s+(?:it|them)\\s+on\\s+top\\s+of\\s+(?:its|their)\\s+owner'?s?'?\\s+deck[.!]?$"
    );
    /**
     * "Play it/them onto the field." — 21-093L Xande and 22-101C Paladin, both reviving from their
     * own Break Zone behind a "If you control N or more …" gate.
     *
     * <p>Deliberately not the dull variant, nor the "…onto the field instead" that 26-099C prints:
     * those carry a second effect the plain play would drop, and the choose chain reads them for
     * itself further down.
     */
    static final Pattern TARGET_ACTION_PLAY_ONTO_FIELD = Pattern.compile(
        "(?i)^play\\s+(?:it|them)\\s+onto\\s+the\\s+field[.!]?$"
    );
    /**
     * "When it is put from the field into the Break Zone this turn, …" — what the pick's own fall later in
     * the turn sets off (2-092C Phantasmal Harlequin breaks itself with the Manikin it boosted). It is
     * done to other cards, so it says nothing of whether the pick is helped.
     */
    static final Pattern CHOOSE_FOLLOWUP_ON_PICKS_FALL = Pattern.compile(
        "(?i)\\bWhen\\s+(?:it|that\\s+Forward|the\\s+chosen\\s+(?:Forward|Character))\\s+is\\s+put\\s+from\\s+the\\s+field\\s+" +
        "into\\s+the\\s+Break\\s+Zone\\s+this\\s+turn,[^.]*\\.?");
    /**
     * "It gains "…"" where the quoted ability is one its controller wants: an attack or damage
     * trigger (12-013C Ninja, 27-104C), an action ability (12-057C Machinist), a protection, a second
     * attack. A granted curse — "This Forward cannot block.", "When this Forward is dealt damage,
     * break this Forward." — is not among them. Matches through the closing quote, so what the
     * granted ability does to some other card can be set aside.
     */
    static final Pattern CHOOSE_FOLLOWUP_GRANTS_ABILITY = Pattern.compile(
        "(?i)\\b(?:it|they)\\s+(?:also\\s+)?gains?\\s+(?<grantquote>[\"'])(?:"
        + "When\\s+this\\s+Forward\\s+(?:attacks|deals)\\b"
        + "|When\\s+this\\s+Forward\\s+is\\s+put\\s+from\\s+the\\s+field\\s+into\\s+the\\s+Break\\s+Zone,\\s+play\\s+this\\b"
        + "|《"
        + "|This\\s+(?:Forward|Character)\\s+(?:can\\s+attack|cannot\\s+become\\s+dull|cannot\\s+be\\s+(?:chosen|broken|blocked))\\b"
        + "|If\\s+this\\s+Forward\\s+is\\s+dealt\\s+damage\\b[^.]*\\bbecomes\\s+0\\b"
        + "|If\\s+this\\s+Forward\\s+deals\\s+damage\\b"
        + ").*?\\.\\k<grantquote>");
    /**
     * Followup wordings that only help the chosen target — power and keyword grants, and
     * activation.  Dragoon 6-104C ("It gains First Strike until the end of the turn") is the
     * motivating case: an AI controller pointing that at the human's Forward is never right.
     */
    static final Pattern CHOOSE_FOLLOWUP_BENEFITS_TARGET = Pattern.compile(
        CHOOSE_FOLLOWUP_GRANTS_ABILITY.pattern() + "|" +
        "(?i)\\b(?:it|they)\\s+(?:gains?\\s+(?:\\+\\d+\\s+power|Haste|First\\s+Strike|Brave)"
        + "|becomes?\\s+active)\\b|\\bActivate\\s+(?:it|them)\\b"
        // 13-100R Leviathan: a shield on the chosen card; 24-099C Siren's zeroes it.
        // 22-001R Auron's is against the opponent's Summons and abilities alone.
        + "|\\bthe\\s+next\\s+damage\\s+dealt\\s+to\\s+(?:it|them)\\s+(?:by\\s+your\\s+opponent's\\s+[^.,]+?\\s+)?"
        + "(?:(?:is|are)\\s+reduced|becomes?\\s+0)\\b"
        // 1-146H Ricard, 1-032C Chemist, 1-056H Josef: the chosen card is kept on the field.
        + "|\\b(?:it|they)\\s+cannot\\s+be\\s+(?:broken|returned)\\b"
        // 9-078C Rinok: the damage the chosen card deals is doubled.
        + "|\\bthe\\s+next\\s+damage\\s+(?:it|they)\\s+deals?\\s+to\\s+a\\s+Forward\\s+becomes\\s+double\\b"
        // 4-144H Relm, 21-102L Gau: a Monster made a Forward for the turn.
        + "|\\bchoose\\s+1\\s+Monster\\.\\s+[^.]*\\bit\\s+also\\s+becomes\\s+a\\s+Forward\\b"
        // 23-018R Palom, 23-110R Porom, 27-102R Tidus, 30-039C Cissnei: Counters their own abilities reward.
        + "|\\bPlace\\s+\\d+\\s+(?:EXP|Guardian|Shuriken)\\s+Counters?\\s+on\\s+(?:it|them)\\b"
        // 2-144C Rosa: the same shield, worded as an instruction.
        + "|\\breduce\\s+the\\s+next\\s+damage\\s+dealt\\s+to\\s+(?:it|them)\\b"
        // 15-007C Samurai, 5-010C Manasvin Warmech: the damage the chosen card deals goes up.
        + "|\\bif\\s+(?:it|they)\\s+deals?\\s+damage\\b[^.]*,\\s+"
        + "(?:the\\s+damage\\s+increases|increase\\s+the\\s+damage)\\s+by\\s+\\d+\\b"
        // 20-081H Fenrir: "It gains "This Forward cannot be chosen by your opponent's Summons.""
        + "|\\b(?:it|they)\\s+gains?\\s+[\"']This\\s+(?:Forward|Character)\\s+cannot\\s+be\\s+chosen\\s+by\\s+"
        + "your\\s+opponent's\\b"
        // 30-057H Kimahri, which prints no side: the turn-long shield goes on the AI's own Forward.
        // 5-136C Flintlock's stops only what would not break it.
        + "|\\bif\\s+(?:it|they)\\s+(?:is|are)\\s+dealt\\s+damage(?:\\s+by\\s+abilities|\\s+less\\s+than\\s+its\\s+power)?,\\s+"
        + "the\\s+damage\\s+becomes\\s+0\\b"
        // Evasion: 2-148H Zemus, 5-052H Arc, 5-072C Spiceacilian.
        + "|\\b(?:it|they)\\s+(?:cannot|can\\s+only)\\s+be\\s+blocked\\b"
        // 14-050R Naja Salaheem: more of the Counters the chosen Character already has.
        + "|\\bDouble\\s+all\\s+Counters\\b"
        // 5-076C Botanist: a card of the chosen one's name comes back to hand.
        + "|\\.\\s+Select\\s+\\d+\\s+\\w+\\s+with\\s+the\\s+same\\s+name\\s+in\\s+your\\s+Break\\s+Zone\\b");
    /** "Its Element becomes Dark." of what is chosen, inside the whole "choose …" text (12-021R Necron). Group {@code element}. */
    static final Pattern CHOSEN_ELEMENT_BECOMES = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+(?:Its|Their)\\s+Elements?\\s+becomes?\\s+(?<element>\\w+)");
    /** A "choose …" whose next sentence is "It cannot block this turn." (5-020R Volker, 5-017C Ninja). */
    static final Pattern CHOSEN_CANNOT_BLOCK = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+(?:it|they)\\s+cannot\\s+block\\s+this\\s+turn\\b");
    /** A "choose …" whose next sentence gives the pick Haste, alone (5-005R Gadot) or behind power (17-086H Red Mage). */
    static final Pattern CHOSEN_GAINS_HASTE = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+[^.\"]*\\b(?:it|they)\\s+gains?\\s+(?:\\+\\d+\\s+power,?\\s+(?:and\\s+)?)?Haste\\b");
    /** "Select 1 Counter placed on it" — what is chosen has to carry one (14-050R, 11-026H, 12-079C). */
    static final Pattern SELECTS_COUNTER_ON_CHOSEN = Pattern.compile(
        "(?i)\\bSelect\\s+1\\s+Counter\\s+placed\\s+on\\s+it\\b");
    /** 17-002L Edgar's waiver, inside the whole "choose …" text: what it chooses needs a special ability. */
    static final Pattern CHOOSE_FOLLOWUP_FREES_SPECIAL = Pattern.compile(
        "(?i)\\bThe\\s+next\\s+time\\s+you\\s+use\\s+its\\s+special\\s+ability\\s+this\\s+turn\\b");
    /**
     * Followup wordings that harm the chosen target.  Checked first so a mixed effect
     * ("Deal it 5000 damage … it gains …") is never treated as a pure buff.
     *
     * <p>Not "Break Zone" (14-029R Shivalry's granted trigger names it), not "cannot be chosen by your
     * opponent's …", "cannot be broken" (1-146H Ricard) or "cannot be returned …" (6-071H Krile), which only
     * ever protect, and not "cannot be blocked" (2-148H Zemus).
     */
    static final Pattern CHOOSE_FOLLOWUP_HARMS_TARGET = Pattern.compile(
        "(?i)\\b(?:deal|break(?!\\s+Zone)|dull|freeze|discard|loses?"
        + "|cannot(?!\\s+be\\s+(?:chosen\\s+by\\s+your\\s+opponent|blocked|broken|returned))|removes?\\s+it|return\\s+it"
        + "|power\\s+becomes?|put\\s+it\\s+into)\\b");
    /**
     * A "choose …" whose very next sentence is a plain harm to the pick: "Freeze them." (15-036H
     * Celes), "Dull it.", "Break it." — nothing a player wants for a card of their own. "Dull it or
     * activate it." offers both.
     */
    static final Pattern CHOOSE_FOLLOWUP_PLAINLY_HARMS = Pattern.compile(
        "(?i)^choose\\s[^.]*\\.\\s+(?:dull|freeze|break)\\s+(?:it|them)\\b(?!\\s+or\\b)");
    /**
     * A "choose …" whose very next sentence spends the pick: "Break it.", "Put it into the Break
     * Zone." or "Remove it from the game.", with or without "You may" in front (Fordola 8-147S), or
     * a condition on the game (8-082R Prompto), group {@code cond}, and now or at a later beginning or
     * end (17-109R Cúchulainn, 4-007H Cyan, 28-043R Gi Nattak). One that asks something of the
     * pick itself ("If its cost is 3 or less, break it.") is left out: which card it wants is told
     * by the condition ({@code GameContext.setAiCostCeiling}, {@code setAiPickCondition}).
     * Only the sentence straight after the choice counts, so a later "break it" belonging to a
     * second choice in the same text does not. See {@code ActionResolver.chooseEffectSpendsTarget}.
     */
    static final Pattern CHOOSE_FOLLOWUP_SPENDS_TARGET = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+(?:at\\s+the\\s+(?:beginning|end)\\s+of\\s+[^.,]*,\\s+)?(?:you\\s+may\\s+|if\\s+(?<cond>(?!(?:it|its|that)\\b)[^.,]*),\\s+)?(?:break\\s+(?:it|them)"
        + "|put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone|remove\\s+(?:it|them)\\s+from\\s+the\\s+game)\\b");
    /** "choose 1 Forward. Place 1 Petrification Counter on it." (22-034H Medusa): as good as gone, for its side. */
    static final Pattern CHOSEN_IS_PETRIFIED = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+Place\\s+\\d+\\s+Petrification\\s+Counters?\\s+on\\s+(?:it|them)\\b");
    /**
     * A card coming back onto the field later in the same ability: "Then, play the removed
     * Forward onto the field dull." (Rinoa 6-041L, Time Mage 3-043C), "Play it onto the field at
     * the end of the turn." (Kytes 15-047R). What turns a removal into a blink.
     */
    static final Pattern REMOVED_CARD_RETURNS_TO_FIELD = Pattern.compile(
        "(?i)\\bplay\\s+(?:it|them|the\\s+removed\\s+(?:Forward|Character|Monster|Backup)s?)\\s+onto\\s+the\\s+field\\b");
    /**
     * A blink: a "choose …" whose pick is removed from the game and, in the very next sentence,
     * played back onto the field — Rinoa 6-041L, Time Mage 3-043C, Unei 10-023H ("Then, play the
     * removed Forward onto the field dull"), Kytes 15-047R, Ghost (VII) 20-046C, Cactuar Conductor
     * 26-049R ("Play it onto the field at the end of the turn"). Unlike
     * {@link #REMOVED_CARD_RETURNS_TO_FIELD}, nothing may stand between the two: Hojo 14-072R's
     * "When you do so, choose 1 Forward in your Break Zone … Play it onto the field." plays a
     * different card.
     */
    static final Pattern CHOOSE_FOLLOWUP_BLINKS_TARGET = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+remove\\s+(?:it|them)\\s+from\\s+the\\s+game\\.\\s+(?:Then,?\\s+)?"
        + "play\\s+(?:it|them|the\\s+removed\\s+(?:Forward|Character|Monster|Backup)s?)\\s+onto\\s+the\\s+field\\b");
    /**
     * A "choose …" whose next sentence returns the pick to its owner's hand: Tidus 7-117C, Yaag Rosch
     * 7-123R, Miounne 5-067R ("You may return it…"), Luzaf 14-114R. Paid as a price or used as a
     * save; see {@code ActionResolver.chooseEffectBouncesTarget}.
     */
    static final Pattern CHOOSE_FOLLOWUP_BOUNCES_TARGET = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+(?:you\\s+may\\s+)?return\\s+(?:it|them)\\s+to\\s+(?:its|their)\\s+"
        + "owners?'?s?\\s+hands?\\b");
    /**
     * A "choose …" whose followup shields the pick: "It cannot be broken this turn." (Titan 1-110C),
     * "the damage becomes 0 instead" (Mist Dragon 9-068H), "cannot be chosen by your opponent's …"
     * (Fenrir 20-081H), "the next damage dealt to it is reduced …" (Leviathan 13-100R).
     */
    static final Pattern CHOOSE_FOLLOWUP_SHIELDS_TARGET = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+.*?(?:cannot\\s+be\\s+broken|damage\\s+becomes\\s+0"
        + "|cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's|next\\s+damage\\s+dealt\\s+to\\s+(?:it|them))");
    /**
     * A "choose …" whose next sentence activates the pick: "Activate it.", with or without a
     * condition in front: "If any cards you own are removed from the game, activate them." (Bartz 24-050C).
     */
    static final Pattern CHOOSE_FOLLOWUP_ACTIVATES_TARGET = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+(?:if\\s[^.]*,\\s+)?activate\\s+(?:it|them)\\b");
    /** "Dull 1 active Wind Forward you control" (29-050C Chocobo) as the choice it is paid by. */
    static final Pattern CHOOSE_FOLLOWUP_DULLS_OWN = Pattern.compile(
        "(?i)^choose\\s+\\d+\\s+active\\s[^.]*\\byou\\s+control\\.\\s+dull\\s+(?:it|them)\\.?$");
    /**
     * A "choose …" whose next sentence dulls the pick: "Dull it.", "Dull them.", "Dull it and Freeze
     * it." (Yazoo 11-040C), with or without a condition in front: "If the number of Forwards your
     * opponent controls is greater than the number of Forwards you control, dull it." (Ravus 9-100R).
     * See {@code ActionResolver.aiTargetStateOf}.
     */
    static final Pattern CHOOSE_FOLLOWUP_DULLS_TARGET = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+(?:you\\s+may\\s+|if\\s[^.]*,\\s+)?dull\\s+(?:it|them)\\b");
    /** A "choose …" whose next sentence freezes the pick: "Freeze it." (Kadaj 11-027R), or "If …, Freeze it." */
    static final Pattern CHOOSE_FOLLOWUP_FREEZES_TARGET = Pattern.compile(
        "(?i)\\bchoose\\s[^.]*\\.\\s+(?:you\\s+may\\s+|if\\s[^.]*,\\s+)?freeze\\s+(?:it|them)\\b");
    /**
     * An auto ability whose whole effect is a price its controller pays and nothing more, read end
     * to end with {@code matches()}: "choose 1 Character you control. Break it." (Delita 1-112R),
     * "… Remove it from the game." (Graff 25-116H), "… Return it to its owner's hand." (Tidus
     * 7-117C), "Dadaluma deals you 1 point of damage." (11-011R), "discard 2 cards." (Tifa
     * 20-077L), "your opponent gains control of Leon." (6-063H), "your opponent may play 1 Backup
     * of cost 2 or less from their hand onto the field." (Shadow Lord 12-071R). A text with any
     * payoff after the price (Sephiroth 29-087L's "Draw 2 cards.") does not match.
     */
    static final Pattern EFFECT_IS_ONLY_A_PRICE = Pattern.compile(
        "(?i)(?:choose\\s+\\d+\\s[^.]*\\byou\\s+control\\.\\s+(?:break\\s+(?:it|them)"
        + "|remove\\s+(?:it|them)\\s+from\\s+the\\s+game"
        + "|return\\s+(?:it|them)\\s+to\\s+(?:its|their)\\s+owners?'s?\\s+hands?"
        + "|put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone)"
        + "|[^.]+\\s+deals\\s+you\\s+\\d+\\s+points?\\s+of\\s+damage"
        + "|discard\\s+\\d+\\s+cards?(?:\\s+from\\s+your\\s+hand)?"
        + "|your\\s+opponent\\s+gains\\s+control\\s+of\\s+[^.]+"
        + "|your\\s+opponent\\s+may\\s+play\\s+[^.]+\\s+onto\\s+the\\s+field)\\.?\\s*");
    /**
     * Matches the boilerplate "(Units must be 1000.)" / "(damage must be in increments of 1000)"
     * clarification that appears after "divide/split damage among chosen targets as you like/wish"
     * effects (e.g. Yuffie, Faris) — purely restates the standard rounding rule.
     */
    static final Pattern DAMAGE_INCREMENT_CLARIFICATION = Pattern.compile(
        "(?i)\\(\\s*(?:Units?\\s+must\\s+be\\s+\\d+\\.?|damage\\s+must\\s+be\\s+in\\s+increments\\s+of\\s+\\d+)\\s*\\)\\.?"
    );
    /** {@link #DAMAGE_INCREMENT_CLARIFICATION} with the space in front of it, for removing it whole. */
    static final Pattern DAMAGE_INCREMENT_CLARIFICATION_SPACED = Pattern.compile(
        "\\s*(?:" + DAMAGE_INCREMENT_CLARIFICATION.pattern() + ")"
    );
    /**
     * Matches "Divide N damage among them as you like/equally" or "...split [it] as you wish/like
     * among the chosen ..." — a chosen-target damage allocation left to the controller's discretion
     * (e.g. Yuffie, Faris). The actual allocation is handled by {@link GameContext#divideDamageAmount};
     * this is used only to name the followup for description purposes.
     */
    static final Pattern FOLLOWUP_DIVIDE_DAMAGE_AMONG_CHOSEN = Pattern.compile(
        "(?i)\\b(?:divide\\s+\\d+\\s+damage\\s+among\\s+them|split\\s+(?:it\\s+)?as\\s+you\\s+(?:like|wish))\\b"
    );

    // =========================================================================================
    // Granted keyword clauses
    // =========================================================================================
    /**
     * Matches an action ability that temporarily grants the source card its own "deals damage to a
     * Forward → damage increases" field ability:
     * "[Self] gains \"If [Self] deals damage to a Forward, the damage increases by N instead.\"
     * until the end of the turn." (Delita 16-014R). Both the card that "gains" the ability and the
     * subject named inside the quoted ability must be the source card. The granted ability lasts the
     * turn, which is exactly a self outgoing-flat-boost this turn.
     */
    static final Pattern GAINS_OUTGOING_DMG_BOOST_UNTIL_EOT = Pattern.compile(
        "(?i)^(?<subject>.+?)\\s+gains\\s+\"If\\s+(?<inner>.+?)\\s+deals\\s+damage\\s+to\\s+a\\s+Forward" +
        "(?:\\s+opponent\\s+controls?)?,?\\s+the\\s+damage\\s+increases?\\s+by\\s+(?<amount>\\d+)(?:\\s+instead)?\\.\"\\s+" +
        "until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$");
    /**
     * A quoted "[Self] can attack twice/N times in the same turn." field ability being granted.
     * Group {@code count} is absent for the "twice" wording; "3 times" appears on Bartz Re-078H's
     * Rapid Fire and Gilgamesh (FFBE) 14-023L. Mirrors {@code CardData.FIELD_CAN_ATTACK_TWICE},
     * which reads the same sentence when it is printed rather than granted.
     */
    static final Pattern GRANTED_CAN_ATTACK_TWICE = Pattern.compile(
        "(?i)^(?<subj>.+?)\\s+can\\s+attack\\s+(?:twice|(?<count>\\d+)\\s+times)\\s+" +
        "(?:in\\s+the\\s+same\\s+turn|per\\s+turn)[.!]?$");
    /** A quoted "[Self] cannot be blocked by a Forward of cost N or more/less." field ability being granted. */
    /**
     * <p>Brought into line with {@code CardData.FIELD_CANNOT_BE_BLOCKED_BY_COST}, the printed reader
     * it mirrors: the article and the plural are both optional, and so is the comparator. Written
     * narrower than its twin it missed 4-057R Koboldroid Yin's "by Forwards of cost 3 or more" —
     * the same restriction in the plural — and the become-a-Forward branch that hands it over
     * dropped the clause in silence.
     *
     * <p>An absent comparator means "or more", as it does on the printed side. Read the other way
     * a bare threshold would invert the restriction, so the call sites test for {@code less} rather
     * than for {@code more}.
     */
    static final Pattern GRANTED_CANNOT_BE_BLOCKED_BY_COST = Pattern.compile(
        "(?i)^(?<subj>.+?)\\s+cannot\\s+be\\s+blocked\\s+by\\s+(?:a\\s+)?Forwards?\\s+of\\s+cost\\s+" +
        "(?<cost>\\d+)(?:\\s+or\\s+(?<cmp>more|less))?[.!]?$");
    /**
     * A quoted "[Self] cannot be blocked by a Forward of power N or more/less." field ability being
     * granted — Iris 12-117R, whose second modal option hands itself the sentence Ark Angel MR
     * 8-045R prints permanently. Mirrors {@link CardData#parseFieldCannotBeBlockedByPower}, which
     * reads the printed form, and sits beside the cost twin above because the wordings differ only
     * in that noun.
     */
    static final Pattern GRANTED_CANNOT_BE_BLOCKED_BY_POWER = Pattern.compile(
        "(?i)^(?<subj>.+?)\\s+cannot\\s+be\\s+blocked\\s+by\\s+a\\s+Forward\\s+of\\s+power\\s+(?<power>\\d+)(?:\\s+or\\s+(?<cmp>more|less))?[.!]?$");
    /**
     * A quoted "[Self] cannot block." field ability being granted — the printed form of the same
     * sentence is {@code CardData.FIELD_CANNOT_BLOCK}, read there into {@code cannotBlockAtAll()}.
     *
     * <p>Anchored, so it cannot be reached by the "cannot be blocked" wordings above: "be blocked"
     * never leaves the subject group ending immediately before "cannot block".
     */
    /**
     * A quoted "[Self] cannot be blocked by a Forward with a power greater than [its own]." being
     * granted — Deathgaze 5-063H, who hands it to himself with the Forward body it restricts.
     *
     * <p>The relative twin of {@link #GRANTED_CANNOT_BE_BLOCKED_BY_POWER}, and mirrors
     * {@code CardData.FIELD_CANNOT_BE_BLOCKED_BY_HIGHER_POWER}, which reads Lann 1-027H's printed
     * copy — including its back-reference group, since the sentence names the card either by
     * pronoun ("greater than his") or by possessive ("greater than Deathgaze's").
     *
     * <p>Checked ahead of {@link #GRANTED_CANNOT_BLOCK}, which anchors on "cannot block" and so
     * cannot reach a "cannot be blocked" sentence — the order is for the reader, not the matcher.
     */
    static final Pattern GRANTED_CANNOT_BE_BLOCKED_BY_HIGHER_POWER = Pattern.compile(
        "(?i)^(?<subj>.+?)\\s+cannot\\s+be\\s+blocked\\s+by\\s+a\\s+Forward\\s+with\\s+a\\s+power" +
        "\\s+greater\\s+than\\s+(?<ref>his|hers|its|theirs|\\S.*?'s)[.!]?$");
    static final Pattern GRANTED_CANNOT_BLOCK = Pattern.compile(
        "(?i)^(?<subj>.+?)\\s+cannot\\s+block[.!]?$");
    /**
     * Matches both printed wordings of source-scoped EX Burst suppression:
     * <ul>
     *   <li>"Any card [of cost N or less] put in the Damage Zone due to [Name] cannot use its
     *       EX Burst." — Exdeath 1-122H, Arborous Simulacrum 2-118C</li>
     *   <li>"EX Bursts of cards [of cost N or less] put into the Damage Zone due to [Name] cannot
     *       be used." — Shadow Lord B-007 as a printed field ability, and the clause Shadow Lord
     *       12-071R grants itself until end of turn</li>
     * </ul>
     *
     * <p>Distinct from {@link #EX_BURST_SUPPRESSION_PATTERN}, whose "due to this ability" wording
     * spans only one resolution — here the suppression is keyed to the named card, so it applies
     * to that card's combat damage too.
     */
    static final Pattern EX_BURST_SUPPRESSION_BY_SOURCE = Pattern.compile(
        "(?i)(?:" +
            "Any\\s+cards?(?:\\s+of\\s+cost\\s+(?<cost1>\\d+)\\s+or\\s+less)?\\s+put\\s+in(?:to)?\\s+" +
            "the\\s+Damage\\s+Zone\\s+due\\s+to\\s+(?<subj1>.+?)\\s+cannot\\s+use\\s+(?:its|their)\\s+EX\\s+Bursts?" +
        "|" +
            "EX\\s+Bursts?\\s+of\\s+cards?(?:\\s+of\\s+cost\\s+(?<cost2>\\d+)\\s+or\\s+less)?\\s+put\\s+in(?:to)?\\s+" +
            "the\\s+Damage\\s+Zone\\s+due\\s+to\\s+(?<subj2>.+?)\\s+cannot\\s+be\\s+used" +
        ")[.!]?");
    /**
     * "[Self] gains \"[quoted field ability]\" until the end of the turn." (e.g. Tsukinowa).
     *
     * <p>Either quote character is accepted: when this wording is itself nested inside a
     * "select 1 of the 2 following actions" option, the printed text uses single quotes for the
     * inner ability because the option already spent the double quotes (Caius 18-108H).
     */
    static final Pattern GAINS_QUOTED_FIELD_ABILITY_UNTIL_EOT = Pattern.compile(
        "(?i)^(?<subject>.+?)\\s+gains\\s+(?<q>[\"'])(?<quoted>.+?)\\k<q>\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$");
    /**
     * "activate [Self] and [Self] gains …" — 28-097H Vaan's payoff, one sentence carrying two
     * effects on the same card. Anchored, and the subject must repeat: {@code rest} is handed back
     * as "[Self] gains {@code rest}", so both halves are read by the parsers that already own them.
     */
    static final Pattern ACTIVATE_SELF_AND_SELF_GAINS = Pattern.compile(
        "(?is)^activate\\s+(?<subject>[^\"',.]+?)\\s+and\\s+\\k<subject>\\s+gains\\s+(?<rest>.+)$");
    /**
     * "[Self] gains \"[ability]\"[ and \"[ability]\"] (This effect does not end at the end of the
     * turn.)" — the priming payoff on Odin (XVI) 29-118L and 24-112L.
     *
     * <p>The parenthetical is what separates this from
     * {@link #GAINS_QUOTED_FIELD_ABILITY_UNTIL_EOT}: the grant outlasts the turn, so it routes to
     * the permanent grant primitives rather than the end-of-turn ones. Up to two quoted abilities
     * may be joined by "and" (24-112L grants an attack trigger and a second-attack permission).
     */
    static final Pattern GAINS_QUOTED_ABILITIES_PERMANENT = Pattern.compile(
        "(?i)^(?<subject>.+?)\\s+gains\\s+\"(?<q1>.+?)\"(?:\\s+and\\s+\"(?<q2>.+?)\")?\\s*" +
        "\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\)[.!]?$");
    /**
     * "[Self] gains [keywords] and \"[ability]\" (This effect does not end at the end of the
     * turn.)" — Snovlinka 27-112H's first option, which hands itself Haste and a damage doubler
     * at once and keeps both.
     *
     * <p>The keyword-carrying sibling of {@link #GAINS_QUOTED_ABILITIES_PERMANENT}, kept separate
     * for the reason {@link #FOLLOWUP_GAINS_POWER_AND_QUOTED_ABILITY_PERMANENT} is: each
     * combination of payloads puts its parts in a different order, and one pattern spanning them
     * all would be a regex none of the three printings could be read out of.
     *
     * <p>Either quote style is accepted and the closing one must match the opening, through a
     * back-reference. This clause is nested inside a {@code SELECT_FOLLOWING_ACTIONS} option, so
     * the outer quotes are already spent on the option itself and the ability is printed in the
     * other style — a pattern fixed on double quotes could not see it at all.
     */
    static final Pattern GAINS_KEYWORDS_AND_QUOTED_ABILITY_PERMANENT = Pattern.compile(
        "(?i)^(?<subject>.+?)\\s+gains\\s+" +
        "(?<keywords>(?:Haste|First\\s+Strike|Brave)" +
            "(?:\\s*,\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "\\s+and\\s+(?<q>[\"'])(?<quoted>.+?)\\k<q>\\s*" +
        "\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\)[.!]?$");
    /**
     * A granted "[CardName] must attack once per turn if possible." clause (Roche 29-076H).
     * Group {@code subj} — the compelled card, which must be the grant's own source.
     *
     * <p>Distinct from {@link #FOLLOWUP_MUST_ATTACK}'s "it must attack this turn if possible":
     * that one binds for the turn it is applied, this one re-arms every turn.
     */
    static final Pattern GRANTED_MUST_ATTACK_ONCE_PER_TURN = Pattern.compile(
        "(?i)^(?<subj>.+?)\\s+must\\s+attack\\s+once\\s+per\\s+turn\\s+if\\s+possible[.!]?$");
    /**
     * The block-side twin of {@link #GRANTED_MUST_ATTACK_ONCE_PER_TURN}, in the two orders it is
     * printed: "This Forward must block if possible." (Tulien 21-072H) and the older "If possible,
     * this Forward must block." Group {@code subj} or {@code subj2} carries the subject, whichever
     * branch matched — the caller puts both through {@link #GRANTED_CLAUSE_SELF_SUBJECT} to confirm
     * the clause is talking about its new carrier.
     */
    static final Pattern GRANTED_MUST_BLOCK_IF_POSSIBLE = Pattern.compile(
        "(?i)^(?:If\\s+possible,\\s+(?<subj2>.+?)\\s+must\\s+block" +
        "|(?<subj>.+?)\\s+must\\s+block\\s+if\\s+possible)[.!]?$");

    // =========================================================================================
    // Permanent self grants
    // =========================================================================================
    /**
     * "[Self] gains [traits | \"[quoted ability]\"] and [Self]'s power becomes N." — a grant that
     * states no duration, and so lasts as long as the card stays on the field (Hyoh 16-097H,
     * Ramza 16-017R). Some printings spell the same thing out in a trailing
     * "(This effect does not end at the end of the turn.)" (Roche 29-076H, Young Excenmille
     * 23-100L), which is reminder text rather than a different effect — hence the optional group.
     *
     * <p>Hyoh's own card carries the reminder as a separate card-level line ("These effects…",
     * plural, covering both abilities), and that line never reaches the resolver — which is why
     * permanence here comes from the <em>absence</em> of a stated duration rather than from the
     * parenthetical.
     *
     * <p>The leading anchor is what separates this from
     * {@link #STANDALONE_SELF_BASE_POWER_BECOMES_UNTIL}, whose otherwise identical wording opens
     * "Until the end of the turn, …". That prefix would be captured into {@code subject} and fail
     * the name check, but the lookahead states the intent and fails faster.
     *
     * <p>Groups: {@code subject} and {@code powersubject} — both must equal the source's name;
     * exactly one of {@code traits} / {@code quoted}; {@code power} — the new base power.
     */
    static final Pattern SELF_GAINS_AND_BASE_POWER_BECOMES_PERMANENT = Pattern.compile(
        "(?i)^(?!Until\\b)(?<subject>[^\"]+?)\\s+gains\\s+" +
        "(?:\"(?<quoted>.+?)\"|(?<traits>(?:Haste|First\\s+Strike|Brave)" +
        "(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*))\\s+and\\s+" +
        "(?<powersubject>.+?)'s\\s+power\\s+becomes\\s+(?<power>\\d+)[.!]?" +
        "(?:\\s*\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\))?" +
        "[.!]?\\s*$");
    /**
     * Matches "[Self] gains [traits] and "[quoted]"." — the trait-list sibling of
     * {@link #SELF_GAINS_AND_BASE_POWER_BECOMES_PERMANENT}, whose second half is a quoted
     * permission rather than a new base power (Ramza 16-017R: "Ramza gains First Strike, Brave and
     * "Ramza can attack twice in the same turn."").
     *
     * <p>No duration is printed, so the grant lasts while the card stays on the field — the same
     * reading its sibling takes, and the reason both are named "permanent". The reminder line some
     * printings add is accepted in either number ("This effect does not" / "These effects don't"),
     * since a sentence granting two things pluralises it.
     *
     * <p>The subject group excludes quote characters, and the negative lookahead refuses a leading
     * "Until the end of the turn, …", so that wording cannot be read as a subject — both for the
     * reason the sibling gives.
     */
    static final Pattern SELF_GAINS_TRAITS_AND_QUOTED_PERMANENT = Pattern.compile(
        "(?i)^(?!Until\\b)(?<subject>[^\"]+?)\\s+gains\\s+" +
        // "+N power" ahead of the keywords, or in place of them (11-135S Vincent, 16-102R Lann).
        // With power the reminder is required — see tryParseSelfGainsTraitsAndQuotedPermanent.
        "(?:\\+(?<amount>\\d+)\\s+power)?" +
        "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)\\s+and\\s+" +
        "\"(?<quoted>.+?)\"[.!]?" +
        "(?<perm>\\s*\\(Th(?:is|ese)\\s+effects?\\s+(?:does\\s+not|do\\s+not|don't)\\s+end\\s+" +
        "at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\))?" +
        "[.!]?\\s*$");
    /**
     * "[Self] gains [+N power][, Haste[, First Strike][ and Brave]] (This effect does not end at
     * the end of the turn.)" — 8-147S Fordola's payoff.
     *
     * <p>The parenthetical is what separates this from {@link #SELF_POWER_BOOST}, whose otherwise
     * identical wording ends in "until the end of the turn" and routes to the end-of-turn boost
     * primitive.  Carries no quoted clause on purpose: a grant that also hands over a quoted
     * ability is {@link #GAINS_QUOTED_ABILITIES_PERMANENT}'s business, and the {@code [^"]} guard
     * on the trait run keeps this pattern from claiming half of one.
     */
    static final Pattern SELF_POWER_BOOST_PERMANENT = Pattern.compile(
        "(?i)^(?<subject>[^\"]+?)\\s+gains?\\s+" +
        "(?:\\+(?<amount>\\d+)\\s+power)?" +
        "(?<traits>(?:\\s*,?\\s*(?:and\\s+)?(?:Haste|First\\s+Strike|Brave))*)" +
        "\\s*[.!]?\\s*" +
        "\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.?\\)[.!]?$");
    /**
     * Matches "You may remove it/them from the game" — the optional form of
     * {@link #FOLLOWUP_REMOVE_FROM_GAME}, whose pattern is a suffix of this one and would
     * otherwise claim it and remove the card without asking.
     */
    static final Pattern FOLLOWUP_MAY_REMOVE_FROM_GAME = Pattern.compile(
        "(?i)You\\s+may\\s+remove\\s+(?:it|them)\\s+from\\s+(?:the\\s+)?game[.!]?");
    /**
     * Matches a sentence opening with "When/If you do so, …" — one whose effect is contingent on
     * the step described before it.
     *
     * <p>Used by the compound-sentence fallback in {@code parse()}: that fallback drops sentences
     * it cannot resolve, which is safe only while the sentences are independent. A dropped
     * conditional means the surviving ones are the payoff of an unresolved step, and running them
     * grants the payoff for free.
     */
    static final Pattern DO_SO_CONDITIONAL_SENTENCE = Pattern.compile(
        "(?i)^(?:When|If)\\s+you\\s+do\\s+so,");
    /**
     * "Until the end of the turn, all the Forwards … gain/lose N power and [Self] gains …" — 13-114H
     * Kunshira. {@code mass} and {@code self} are each a sentence of their own once the turn scope is
     * put back in front of them.
     */
    static final Pattern UNTIL_EOT_ALL_FIELD_POWER_AND_SELF_GAINS = Pattern.compile(
        "(?i)^(?<lead>Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)(?<mass>all\\s+the\\s+[^\"]+?\\s+(?:gain|lose)\\s+\\+?\\d+\\s+power)"
            + "\\s+and\\s+(?<self>(?<subject>[^\"]+?)\\s+gains\\s+.+)$"
    );
    /**
     * "Until the end of the turn, [Self] gains [+N power][, traits] and \"[quoted field ability]\"."
     * (e.g. Ace, Tifa). Applies the power/trait boost via {@link GameContext#boostSourceForward} and
     * routes the quoted ability to its grant primitive; returns {@code null} when the quoted ability
     * isn't a supported self-grant.
     */
    static final Pattern UNTIL_EOT_GAINS_POWER_TRAITS_AND_QUOTED = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+(?<subject>.+?)\\s+gains\\s+" +
        "(?<boosts>.+?)\\s+and\\s+\"(?<quoted>.+?)\"[.!]?$");
    /**
     * "Until the end of the turn, [Self] gains +N power[, keywords] and "[Self] cannot be chosen by
     * your opponent's …"", with an optional second quoted passive — 14-065L Cloud, 15-094L Nyx,
     * 16-024H Vincent, 17-071R Dorando, 21-131S Warrior of Light.
     * Groups: {@code subject}, {@code boosts}, {@code quote1}, {@code quote2}.
     */
    static final Pattern UNTIL_EOT_SELF_GAINS_POWER_AND_QUOTED_SHIELD = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+(?<subject>[^\"]+?)\\s+gains\\s+" +
        "(?<boosts>\\+\\d+\\s+power[^\"]*?),?\\s+(?:and\\s+)?\"(?<quote1>[^\"]+)\"" +
        "(?:\\s+and\\s+\"(?<quote2>[^\"]+)\")?[.!]?$");
    static final Pattern POWER_AMOUNT_PLUS = Pattern.compile("(?i)\\+(\\d+)\\s+power");
    /**
     * "Until the end of the turn, [Self] doubles its power and gains \"[quoted ability]\"." —
     * 17-084C Lorenzo, whose grant is "When Lorenzo deals damage to your opponent, choose 1
     * Character in your Break Zone. Add it to your hand."
     *
     * <p>The doubling twin of {@link #UNTIL_EOT_GAINS_POWER_TRAITS_AND_QUOTED}. Anchored end to
     * end: under find() the Choose chain claimed the "choose 1 Character …" inside the quotation
     * and ran it on the spot, so Lorenzo salvaged a card every time he attacked, whether he dealt
     * damage or not, and never doubled.
     */
    static final Pattern UNTIL_EOT_DOUBLES_POWER_AND_QUOTED = Pattern.compile(
        "(?i)^Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+(?<subject>.+?)\\s+doubles?\\s+its\\s+power" +
        "\\s+and\\s+gains\\s+\"(?<quoted>.+?)\"[.!]?$");
    /**
     * "Remove it/them from the game for as long as [Name] is on the field." (Necron ETB) —
     * temporary exile that ends when the named watcher leaves the field.
     */
    static final Pattern FOLLOWUP_REMOVE_FROM_GAME_WHILE_ON_FIELD = Pattern.compile(
        "(?i)Remove\\s+(?:it|them)\\s+from\\s+the\\s+game\\s+for\\s+as\\s+long\\s+as\\s+" +
        "(?<name>.+?)\\s+is\\s+on\\s+the\\s+field\\.?"
    );
    /**
     * "Choose 1 card removed by [Name]'s ability. Put it into the Break Zone." (Necron action
     * ability) — only targets cards exiled by this specific source instance's ETB ability;
     * moving one to the Break Zone cancels its pending return to the field.
     */
    static final Pattern CHOOSE_CARD_REMOVED_BY_SOURCE_TO_BZ = Pattern.compile(
        "(?i)Choose\\s+1\\s+card\\s+removed\\s+by\\s+(?<name>.+?)'s\\s+ability\\.\\s*" +
        "Put\\s+it\\s+into\\s+the\\s+Break\\s+Zone\\.?"
    );
    /**
     * 13-081H Lightning: "Choose up to N Forwards opponent controls or Forwards in your Break Zone.
     * Remove them from the game."
     *
     * <p>One allowance spent across two zones, which the choose chain cannot express: its
     * {@code zone} group switches a selection between the field and a Break Zone rather than
     * spanning both, so "up to 2" would have become two separate twos. Read whole here and handed
     * to {@link GameContext#selectForwardsOppFieldOrOwnBreakZone}, which offers the union.
     *
     * <p>Groups: {@code upto} — non-null when the count is a maximum rather than a requirement;
     * {@code count}.
     */
    static final Pattern CHOOSE_OPP_FWDS_OR_OWN_BZ_FWDS_RFG = Pattern.compile(
        "(?i)^Choose\\s+(?<upto>up\\s+to\\s+)?(?<count>\\d+)\\s+Forwards?\\s+" +
        "(?:your\\s+)?opponent\\s+controls?\\s+or\\s+Forwards?\\s+in\\s+your\\s+Break\\s+Zone[.!]\\s+" +
        "Remove\\s+them\\s+from\\s+the\\s+game[.!]?$"
    );

    // =========================================================================================
    // Cost payment and sequencing
    // =========================================================================================
    /**
     * "Until the end of your turn, you can cast [CardName] removed by this ability's cost."
     * (Sephiroth) — registers the card instance(s) removed from the game while paying this
     * ability's costs as castable from the RFP zone for the rest of the turn.
     */
    static final Pattern CAST_RFG_COST_CARD_THIS_TURN = Pattern.compile(
        "(?i)Until\\s+the\\s+end\\s+of\\s+(?:your|the)\\s+turn,?\\s+you\\s+(?:can|may)\\s+cast\\s+" +
        "(?<name>.+?)\\s+removed\\s+by\\s+this\\s+ability(?:'s\\s+cost)?[.!]?"
    );
    /** "X. When/If you do so, Y" — {@code primary} is X, {@code followup} Y, {@code when} set for "When". */
    static final Pattern WHEN_YOU_DO_SO_SEQUENCE = Pattern.compile(
        "(?is)(?<primary>.+?)\\.\\s+(?:(?<when>When)|If)\\s+you\\s+do\\s+so,?\\s+(?<followup>.+)"
    );
    /**
     * "When you do so" anywhere in a text: where the part an ability chooses for as it goes on the
     * Stack ends, since what follows is a delayed auto ability that chooses its own (rule 11.8.17).
     */
    static final Pattern WHEN_YOU_DO_SO_CLAUSE = Pattern.compile("(?i)\\bWhen\\s+you\\s+do\\s+so\\b");
    /**
     * A later sentence that is a delayed auto ability with a choice of its own: "When you discard a
     * Forward by this effect, choose …" (20-112C), "In addition, when you reveal 4 or more, choose …"
     * (12-089C), "When it is put from the field into the Break Zone this turn, choose …" (1-211S).
     */
    static final Pattern DELAYED_ABILITY_THAT_CHOOSES = Pattern.compile(
        "(?i)(?<=[.!)])\\s+(?:In\\s+addition,\\s+)?When\\s[^.\"]*?\\bchoose\\b"
    );
    /** An effect that takes what it chose off the field: read by the AI, which aims a second one elsewhere. */
    static final Pattern TAKES_CHOSEN_OFF_FIELD = Pattern.compile(
        "(?i)\\bbreak\\s+(?:it|them)\\b|\\breturn\\s+(?:it|them)\\s+to\\b|\\bremove\\s+(?:it|them)\\s+from\\s+the\\s+game\\b" +
        "|\\bput\\s+(?:it|them)\\s+(?:at|on|into|under)\\b"
    );
    /**
     * Matches the optional-cost replay clause appended to Special abilities:
     * "You may [cost]. When/If you do so, use this (special) ability again without paying the cost."
     * Three cost variants:
     * <ul>
     *   <li>{@code payCost}     — element name from "pay 《Earth》"</li>
     *   <li>{@code dullName}    — card name from "dull active &lt;cardName&gt;"</li>
     *   <li>{@code discardName} — card name from "discard 1 Card Name &lt;cardName&gt;"</li>
     * </ul>
     */
    static final Pattern MAY_COST_REPLAY_ABILITY = Pattern.compile(
        "(?i)You\\s+may\\s+(?:" +
            "pay\\s+《(?<payCost>[^》]+)》" +
            "|dull\\s+active\\s+(?<dullName>[^.,]+)" +
            "|discard\\s+1\\s+Card\\s+Name\\s+(?<discardName>[^.,]+)" +
        ")\\s*[.,]?\\s+(?:(?<when>When)|If)\\s+you\\s+do\\s+so,?\\s+" +
        "use\\s+this\\s+(?:special\\s+)?ability\\s+again\\s+without\\s+paying\\s+the\\s+cost[.!]?"
    );
    /**
     * Matches "[You may] pay 《cost》[《cost》…]. If/When you do so, [effect]." as a whole effect —
     * an optional cost that unlocks something, with no target selection in front of it
     * (Jed 24-096R: "When Jed attacks, you may pay 《C》. If you do so, draw 1 card.").
     *
     * <p>The "you may" is optional because an auto ability's parser lifts it into
     * {@link AutoAbility#youMay()} and hands the effect over starting at "pay". Distinct from
     * {@link #FOLLOWUP_YOU_MAY_PAY_ELEMENT_IF_DO_SO}, which is the same wording appearing
     * <em>after</em> a "Choose 1 …" primary and so applies to the chosen targets.
     * Groups: {@code costs} — the run of 《…》 tokens; {@code effect} — what paying buys.
     */
    static final Pattern MAY_PAY_COST_THEN_EFFECT = Pattern.compile(
        "(?is)^(?:you\\s+may\\s+)?pay\\s+(?<costs>(?:《[^》]+》)+)\\s*[.!]?\\s+" +
        "(?:If|(?<when>When))\\s+you\\s+do\\s+so[,.]?\\s+(?<effect>.+)$"
    );
    /**
     * {@link #MAY_PAY_COST_THEN_EFFECT} with the "You may" required rather than optional. An auto
     * ability's "you may" is lifted into {@link AutoAbility#youMay()} before its effect reaches the
     * resolver, and its payment is charged by the trigger layer, so requiring the words keeps this
     * to sentences parse() itself has to resolve — a SelectFollowingActions option (10-131S Ace).
     */
    static final Pattern YOU_MAY_PAY_CP_RUN_THEN_EFFECT = Pattern.compile(
        "(?is)^you\\s+may\\s+pay\\s+(?<costs>(?:《[^》]+》)+)\\s*[.!]?\\s+" +
        "(?:If|(?<when>When))\\s+you\\s+do\\s+so[,.]?\\s+(?<effect>.+)$"
    );
    /** One 《…》 token of a cost run. */
    static final Pattern COST_TOKEN = Pattern.compile("《([^》]+)》");
    /** Matches "If a Forward you controlled formed a party this turn, &lt;effect&gt;." */
    static final Pattern IF_OWN_FORWARD_FORMED_PARTY = Pattern.compile(
        "(?is)^if\\s+a\\s+Forward\\s+you\\s+controlled\\s+formed\\s+a\\s+party\\s+this\\s+turn,\\s+(?<effect>.+)$"
    );

    /**
     * Matches "if your opponent has discarded a card from their hand due to your Summons or
     * abilities this turn, &lt;effect&gt;" — Werei 15-023R's end-of-turn draw.
     *
     * <p>"your" is optional before "Summons": Cloud of Darkness 14-130H prints the same condition
     * as "due to the Summons or abilities". Both name the same turn fact, which the discard sites
     * record against the player who caused it.
     *
     * <p>Group: {@code effect} — what the condition buys.
     */
    static final Pattern IF_OPP_DISCARDED_FROM_HAND_THIS_TURN = Pattern.compile(
        "(?is)^if\\s+your\\s+opponent\\s+has\\s+discarded\\s+(?:a|1)\\s+card\\s+from\\s+their\\s+hand\\s+" +
        "due\\s+to\\s+(?:your|the)\\s+Summons?\\s+or\\s+abilit(?:y|ies)\\s+this\\s+turn,\\s+(?<effect>.+)$"
    );

    /**
     * Matches Jecht 14-108H's two-tier attacker gate, read as the followup of a "Choose 1 Forward":
     * "If N or more Forwards were attacking this turn, &lt;base&gt;. If M or more Forwards were
     * attacking this turn, &lt;upgrade&gt; instead."
     *
     * <p>"instead" makes the second tier a replacement rather than an addition, so the two are
     * checked highest-first and only one runs. Both arms name the target as "the chosen Forward";
     * the branch rewrites that to "it" before handing each arm to the ordinary target-action chain.
     *
     * <p>Groups: {@code n1}/{@code base} — the lower threshold and what it does;
     * {@code n2}/{@code upgrade} — the higher threshold and what replaces the base at it.
     */
    static final Pattern FOLLOWUP_TIERED_ATTACKERS_THIS_TURN = Pattern.compile(
        "(?is)^If\\s+(?<n1>\\d+)\\s+or\\s+more\\s+Forwards\\s+were\\s+attacking\\s+this\\s+turn,\\s+" +
        "(?<base>.+?)[.]\\s*" +
        "If\\s+(?<n2>\\d+)\\s+or\\s+more\\s+Forwards\\s+were\\s+attacking\\s+this\\s+turn,\\s+" +
        "(?<upgrade>.+?)\\s+instead[.!]?$"
    );
    /**
     * Matches one sentence gated on this turn's attackers: "If N or more [Category X] Forwards were
     * attacking this turn, [also] &lt;effect&gt;." — 19-138S Lightning's two upgrade sentences.
     *
     * <p>The effect stops at the first full stop, so a text carrying a second gated sentence does
     * not match whole and hand the pair to a single payoff parser.
     *
     * <p>Groups: {@code count} — the threshold; {@code cat} — the Category, absent when every
     * Forward counts; {@code effect} — the payoff.
     */
    static final Pattern IF_FORWARDS_ATTACKING_THIS_TURN_GATE = Pattern.compile(
        "(?is)^If\\s+(?<count>\\d+)\\s+or\\s+more\\s+(?:Category\\s+(?<cat>\\S+)\\s+)?" +
        "Forwards\\s+were\\s+attacking\\s+this\\s+turn,\\s*(?<effect>[^.]+)[.]?\\s*$"
    );
    /**
     * "If a &lt;subject&gt; you controlled attacked this turn, &lt;effect&gt;." — 30-040C Chocobo's
     * "if a Job Chocobo or a Card Name Chocobo you controlled attacked this turn, draw 1 card." and
     * 16-042R Lasswell's "if a Job Knight you controlled attacked this turn, your opponent discards 1
     * card from their hand."
     *
     * <p>Anchored, and one sentence: the payoffs find() on their own, and Lasswell's opponent was
     * discarding at the end of every one of his turns with the condition dropped. Groups:
     * {@code subject} — what attacked, alternatives joined by "or a"; {@code effect} — the payoff.
     */
    /**
     * "Choose 1 &lt;filter&gt; you control or 1 &lt;filter&gt; opponent controls. &lt;action&gt;." —
     * 30-026R Zenos's "choose 1 Forward you control or 1 Job Warrior of Light Forward opponent
     * controls. Break it." One choice from two pools, each with its own side and filter.
     *
     * <p>Anchored end to end: CHOOSE_CHARACTER_PATTERN find()s the first half on its own and would
     * break any Forward you control, with the opponent's half dropped. Groups: {@code first},
     * {@code second} — each half from the filter to "controls"; {@code action} — the followup.
     */
    static final Pattern CHOOSE_ONE_FROM_EITHER_POOL = Pattern.compile(
        "(?i)^choose\\s+1\\s+(?<first>[^.]+?\\s+(?:you|(?:your\\s+)?opponent)\\s+controls?)\\s+or\\s+" +
        "1\\s+(?<second>[^.]+?\\s+(?:you|(?:your\\s+)?opponent)\\s+controls?)[.!]\\s+(?<action>[^.]+[.!]?)\\s*$"
    );
    static final Pattern IF_CHARACTER_YOU_CONTROLLED_ATTACKED_GATE = Pattern.compile(
        "(?i)^If\\s+an?\\s+(?<subject>[^,]+?)\\s+you\\s+controlled\\s+attacked\\s+this\\s+turn,\\s*" +
        "(?<effect>[^.]+)[.!]?\\s*$"
    );
    /**
     * Matches "if you control N or less/fewer [Forwards/Backups/Monsters/Characters], [effect]."
     * Groups: {@code max} — the maximum count; {@code type} — card type; {@code effect} — inner effect.
     * {@code job} instead of {@code type} reads 24-090L Leon's "1 or less Job Rebel", which counts
     * Characters of that Job.
     */
    static final Pattern IF_CONTROL_AT_MOST = Pattern.compile(
        "(?is)^if\\s+you\\s+control\\s+(?<max>\\d+)\\s+or\\s+(?:less|fewer)\\s+" +
        "(?:Category\\s+(?<category>\\S+)\\s+)?" +
        "(?:(?<type>Forwards?|Backups?|Monsters?|Characters?)|Job\\s+(?<job>[^,]+?)),\\s+(?<effect>.+)$"
    );
    /**
     * Matches "If all the [Type] you control have [Element] Element, [effect]."
     * Groups: {@code type}, {@code element}, {@code effect}.
     */
    static final Pattern IF_ALL_HAVE_ELEMENT_GATE = Pattern.compile(
        "(?is)^if\\s+all\\s+the\\s+(?<type>Forwards?|Backups?|Characters?|Monsters?)\\s+" +
        "you\\s+control\\s+have\\s+(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)(?:\\s+Element)?,\\s+" +
        "(?<effect>.+)$"
    );
    /**
     * Matches a gated effect whose replacement raises the same count against the same, unrepeated
     * noun — "if you control 3 or more Category FFTA Characters, draw 1 card. If you control 5 or
     * more, draw 2 cards instead." (16-122R Marche, the corpus's only printing).
     *
     * <p>The second clause elides its noun because the first supplied it. Read apart, the two are
     * unreadable: {@code CardData.parseControlCondition} takes the bare "5 or more" for five or
     * more cards of any kind, a strictly easier condition than the card prints, which is why
     * {@code tryParseControlGatedInsteadUpgrade} refuses a count-only condition outright. Matching
     * both clauses in one pattern is what makes the noun recoverable — it is captured once and
     * applied to both thresholds.
     * <ul>
     *   <li>{@code basecount} / {@code upcount} — the two thresholds, low then high</li>
     *   <li>{@code noun} — the filter both thresholds count, printed only on the first</li>
     *   <li>{@code base} / {@code upgrade} — the effect at each threshold</li>
     * </ul>
     */
    static final Pattern CONTROL_GATED_ELIDED_INSTEAD = Pattern.compile(
        "(?is)^if\\s+you\\s+control\\s+(?<basecount>\\d+)\\s+or\\s+more\\s+(?<noun>[^,]+?),\\s+" +
        "(?<base>.+?)[.!]\\s+If\\s+you\\s+control\\s+(?<upcount>\\d+)\\s+or\\s+more,\\s+" +
        "(?<upgrade>.+?)\\s+instead[.!]?\\s*$"
    );

    /**
     * An opening "If &lt;condition&gt;," that governs everything after it, not merely the clause it
     * shares a comma with.
     *
     * <p>Read by {@code independentSentencesOf} to refuse composition. Splitting such an ability
     * into independent sentences lifts every sentence after the first clean out of the gate —
     * 27-068R Prompto drew a card at the beginning of every Attack Phase regardless of whether he
     * controlled the three Forwards his ability demands.
     *
     * <p>Anchored with {@code lookingAt()} at the first sentence only. A conditional appearing
     * later is qualifying its own clause and says nothing about the sentences around it.
     */
    static final Pattern LEADING_CONDITION_SENTENCE = Pattern.compile(
        "(?i)^If\\s+(?:you|your\\s+opponent|it|they|there)\\b"
    );

    /**
     * One more "[and ]Card Name X," item at the head of what a control gate took for its effect.
     *
     * <p>{@link #CONTROL_CONDITION_GATE}'s condition group is reluctant and stops at the first
     * comma, which is the wrong comma when the condition is itself a list — 27-068R Prompto's "if
     * you control a Card Name Noctis Forward, Card Name Ignis Forward, and Card Name Gladiolus
     * Forward, …" asked only for a Noctis, firing on a third of what the card demands.
     *
     * <p>Read by {@code ActionResolverGate.splitControlGate}, which walks these off the front of
     * the effect and back onto the condition. Deliberately narrow: only a literal "Card Name" item
     * is absorbed, so an ordinary "if you control X, do A, then do B" keeps the first comma as its
     * split. Making the group greedy instead would have taken the last comma in the sentence, and
     * the count-mode condition parser matches with {@code find()} — it would happily have read "a
     * Forward" out of the head of "a Forward, draw 1 card" and called that the condition.
     */
    static final Pattern CONTROL_GATE_NAMED_LIST_ITEM = Pattern.compile(
        "(?i)^(?:and\\s+)?(?<item>(?:an?\\s+)?Card\\s+Name\\s+[^,]+?),\\s+"
    );
    /**
     * The "and if" that joins a second condition onto a control gate's: 28-056C Leon's "if you don't
     * control a Card Name Maria and if you don't pay 《2》, put Leon into the Break Zone." Read by
     * {@code ActionResolverGate.splitControlGate}, which moves the second condition onto the effect.
     */
    static final Pattern CONTROL_GATE_AND_IF = Pattern.compile("(?i)\\s+and\\s+if\\s+");

    /** Matches a leading "If you [do not] control &lt;condition&gt;, &lt;effect&gt;" gate. */
    static final Pattern CONTROL_CONDITION_GATE = Pattern.compile(
        "(?is)^if\\s+you\\s+(?<neg>do\\s+not\\s+|don't\\s+)?control\\s+(?<cond>.+?),\\s+(?<effect>.+)$"
    );
    /**
     * Matches "&lt;base&gt;. If you control &lt;condition&gt;, &lt;alternative&gt; instead. [&lt;rest&gt;]" —
     * a replacement clause that swaps the whole base effect for a stronger one when the controller
     * meets a board condition (Black Mage 27-097C: the opponent breaks one of their Forwards of cost
     * 2 or less, or cost 4 or less while you control a Multi-Element Forward).
     *
     * <p>"instead" sits inside the alternative's first sentence, so any sentence after it
     * ({@code rest}) still belongs to the alternative and is re-joined before the branch is parsed.
     * <ul>
     *   <li>Group {@code base} — the effect that applies when the condition is not met</li>
     *   <li>Group {@code cond} — the "you control …" condition</li>
     *   <li>Group {@code alt}  — the replacement effect, up to the word "instead"</li>
     *   <li>Group {@code rest} — further sentences belonging to the replacement effect</li>
     * </ul>
     */
    static final Pattern CONTROL_GATED_INSTEAD_UPGRADE = Pattern.compile(
        "(?is)^(?<base>.+?[.!])\\s+If\\s+you\\s+control\\s+(?<cond>[^,]+?),\\s+" +
        "(?<alt>.+?)\\s+instead[.!]\\s*(?<rest>.*)$"
    );
    /**
     * The card-type noun a "Job X or Card Name Y" choose phrase may hang off either of its
     * branches, as a trailing-anchored replacement string. It names the rows to search rather than
     * part of the job or the name, so it comes off both before they become filters.
     */
    static final String TYPE_NOUN_SUFFIX = "(?i)\\s+(?:Forwards?|Backups?|Monsters?|Characters?)$";
    /** The noun {@link #TYPE_NOUN_SUFFIX} takes off, read for which row it names. */
    static final Pattern TYPE_NOUN_AT_END = Pattern.compile("(?i)\\s(Forwards?|Backups?|Monsters?|Characters?)$");
    /** The same noun, found anywhere in such a phrase, to decide which rows the choose searches. */
    static final Pattern UNION_TYPE_NOUN = Pattern.compile(
        "(?i)\\b(Forwards?|Backups?|Monsters?|Characters?)\\b"
    );

    // =========================================================================================
    // Cast-payment and control gates
    // =========================================================================================
    /**
     * Matches "&lt;base&gt;. If the cost to cast &lt;name&gt; was paid with CP of &lt;n&gt; or
     * more/less different Elements, &lt;tail&gt;." — the Summon form of the cast-payment condition.
     *
     * <p>On a Character the same condition is a prefix on a triggered ability and never reaches
     * this family: {@code CardData}'s {@code FA_CAST_PAYMENT_ELEMENTS} strips it into
     * {@link AutoAbility#castPaymentMinElements()}, and {@code AutoAbilityTriggers} tests it
     * before the effect runs. A Summon carries its whole effect in one unnamed block with no
     * trigger to hang that flag on, so the condition arrives here as a trailing sentence over a
     * base that has already resolved.
     *
     * <p>{@code base} is non-greedy but unambiguous: "If the cost to cast" occurs once in every
     * printing of this family, so only one split point exists.
     */
    static final Pattern CAST_PAYMENT_ELEMENTS_GATE = Pattern.compile(
        // "play" as well as "cast": the 11-xxx printings (11-005C Black Mage Soldier,
        // 11-038C Fencer, 11-080C Monk) word it as playing onto the field, and the
        // condition is the same one. Its "exactly N" sibling has always accepted both.
        "(?is)^(?<base>.+?[.!])\\s+If\\s+the\\s+cost\\s+to\\s+(?:play|cast)\\s+(?<card>[^,]+?)\\s+was\\s+paid\\s+" +
        "with\\s+CP\\s+of\\s+(?<count>\\d+)\\s+or\\s+(?<cmp>more|less)\\s+different\\s+Elements,\\s+" +
        "(?<tail>.+?)\\s*$"
    );
    /**
     * Splits an "&lt;alternative&gt; instead" tail off {@link #CAST_PAYMENT_ELEMENTS_GATE}: the
     * condition replaces the base's last clause rather than adding to it (16-016C Bahamut).
     */
    static final Pattern CAST_PAYMENT_ELEMENTS_TAIL_INSTEAD = Pattern.compile(
        "(?is)^(?<alt>.+?)\\s+instead[.!]?\\s*$"
    );
    /**
     * Matches "If the cost to play/cast &lt;name&gt; didn't include CP of &lt;n&gt; or more
     * different Elements, &lt;effect&gt;." — the negated member of the cast-payment family,
     * printed only by 9-099R Livia, whose payoff is putting herself back into the Break Zone.
     *
     * <p>A prefix over the whole effect rather than the trailing sentence
     * {@link #CAST_PAYMENT_ELEMENTS_GATE} reads, and negated, so neither that pattern nor
     * {@code CardData}'s {@code FA_CAST_PAYMENT_ELEMENTS} — which strips the affirmative wording
     * into {@link AutoAbility#castPaymentMinElements()}, a floor and so unable to express "fewer
     * than" — claims it. Groups: {@code card}, {@code count}, {@code effect}.
     */
    static final Pattern CAST_PAYMENT_ELEMENTS_NOT_INCLUDED_GATE = Pattern.compile(
        "(?is)^If\\s+the\\s+cost\\s+to\\s+(?:play|cast)\\s+(?<card>[^,]+?)\\s+" +
        "didn'?t\\s+include\\s+CP\\s+of\\s+(?<count>\\d+)\\s+or\\s+more\\s+different\\s+Elements,\\s+" +
        "(?<effect>.+?)\\s*$"
    );
    /**
     * Matches "If the cost to play/cast &lt;name&gt; was paid with CP of exactly &lt;n&gt;
     * different Elements, &lt;effect&gt;." — 7-029H Kefka and 9-021R Varis.
     *
     * <p>"Exactly" is a window, not the floor {@code CardData}'s {@code FA_CAST_PAYMENT_ELEMENTS}
     * strips into {@link AutoAbility#castPaymentMinElements()} — which is why that stripper does
     * not claim this wording and the condition survives as a prefix for this gate to read. A
     * fourth Element paid must fail it, and against a floor it would pass.
     *
     * <p>Groups: {@code card}, {@code count}, {@code effect}.
     */
    static final Pattern CAST_PAYMENT_EXACT_ELEMENTS_GATE = Pattern.compile(
        "(?is)^If\\s+the\\s+cost\\s+to\\s+(?:play|cast)\\s+(?<card>[^,]+?)\\s+was\\s+paid\\s+" +
        "with\\s+CP\\s+of\\s+exactly\\s+(?<count>\\d+)\\s+different\\s+Elements,\\s+" +
        "(?<effect>.+?)\\s*$"
    );
    /**
     * Matches "If the cost to play/cast &lt;name&gt; was only paid with &lt;Element&gt; CP,
     * &lt;effect&gt;." — 7-029H Kefka, 7-046R Vata and their siblings.
     *
     * <p>Distinct from {@link #CAST_PAYMENT_ELEMENT_CP_GATE}, which asks whether an Element was
     * <em>among</em> the CP spent ("included Lightning CP"): this one asks whether it was the only
     * one, so a payment mixing in a second Element fails it. Both are anchored prefixes over the
     * whole effect, and their wordings do not overlap.
     *
     * <p>Groups: {@code card}, {@code element}, {@code effect}.
     */
    static final Pattern CAST_PAYMENT_ONLY_ELEMENT_CP_GATE = Pattern.compile(
        "(?is)^If\\s+the\\s+cost\\s+to\\s+(?:play|cast)\\s+(?<card>[^,]+?)\\s+was\\s+only\\s+paid\\s+" +
        "with\\s+(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+CP,\\s+" +
        "(?<effect>.+?)\\s*$"
    );
    /**
     * The gate clause of {@link #CAST_PAYMENT_ONLY_ELEMENT_CP_GATE} on its own — without the effect
     * it guards, and without anchors, so it can be located rather than only matched whole.
     *
     * <p>Wanted for the same reason its "included [Element] CP" sibling
     * {@link #CAST_PAYMENT_ELEMENT_CP_GATE_CLAUSE} is: half of this family prints the gate as a
     * <em>choose followup</em> rather than ahead of the choose ("choose 1 Forward opponent
     * controls. If the cost to play Baugauven was only paid with Fire CP, deal it 7000 damage"),
     * where it has to be recognised at the head of the followup and stripped off it.
     * Groups: {@code name}, {@code element}.
     */
    static final Pattern CAST_PAYMENT_ONLY_ELEMENT_CP_GATE_CLAUSE = Pattern.compile(
        "(?i)If\\s+the\\s+cost\\s+to\\s+(?:play|cast)\\s+(?<name>.+?)\\s+was\\s+only\\s+paid\\s+" +
        "with\\s+(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+CP,\\s+"
    );
    /**
     * Matches "[Until the end of the turn, ]if the CP paid to play/cast &lt;name&gt; was only
     * produced by [&lt;Category X&gt; ]Backups, &lt;effect&gt;." — 7-092C Thancred.
     *
     * <p>The duration sits <em>ahead</em> of the condition on Thancred, which is the whole reason
     * this pattern captures it: the guarded effect ("Thancred gains +2000 power, Haste and First
     * Strike") only parses with the "until the end of the turn," it was printed with, so the
     * parser puts the captured prefix back on the front of the effect before resolving it.
     *
     * <p>Groups: {@code until} — the duration prefix, or null; {@code card}; {@code category} —
     * the Category every paying Backup must carry, or null for any Backup; {@code effect}.
     */
    static final Pattern CAST_CP_PRODUCED_BY_BACKUPS_GATE = Pattern.compile(
        "(?is)^(?<until>Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?" +
        "If\\s+the\\s+CP\\s+paid\\s+to\\s+(?:play|cast)\\s+(?<card>[^,]+?)\\s+was\\s+only\\s+produced\\s+" +
        "by\\s+(?:Category\\s+(?<category>\\S+)\\s+)?Backups,\\s+(?<effect>.+?)\\s*$"
    );
    /**
     * Matches "Your opponent may discard &lt;n&gt; cards. If he/she doesn't, &lt;effect&gt;."
     * — 7-029H Kefka, the corpus's one buy-out offer priced in cards from hand.
     *
     * <p>The opponent holds the decision and the effect is the price of declining, so the two
     * halves are read together: matching only the consequence sentence would apply it whether or
     * not the offer was taken. Groups: {@code count}, {@code effect}.
     */
    static final Pattern OPPONENT_MAY_DISCARD_ELSE_EFFECT = Pattern.compile(
        "(?is)^Your\\s+opponent\\s+may\\s+discard\\s+(?<count>\\d+)\\s+cards?[.!]\\s+" +
        "If\\s+(?:he/she|they|s?he)\\s+doesn'?t(?:\\s+do\\s+so)?,\\s+(?<effect>.+?)\\s*$"
    );
    /**
     * Matches "if you control [cond] other than [name], [effect]."
     * Used for abilities like "if you control a Category FFCC Forward other than Bel Dat, draw 1 card."
     * Tried before {@link #CONTROL_CONDITION_GATE} because it is more specific.
     */
    static final Pattern IF_CONTROL_COND_OTHER_THAN = Pattern.compile(
        "(?is)^if\\s+you\\s+(?<neg>don't\\s+|do\\s+not\\s+)?control\\s+(?<cond>.+?)\\s+other\\s+than\\s+(?<exclude>[^,]+?),\\s+(?<effect>.+)$"
    );
    /**
     * "If &lt;Self&gt; is [dull|active|attacking], &lt;effect&gt;." — a whole triggered ability
     * gated on the state of the card that prints it. 15-046C Dancer, whose end-of-turn sweep only
     * fires on a turn it spent dulled.
     *
     * <p>Distinct from the field-ability spelling {@code IF_CARD_IS_STATE_BOOST} reads, which is
     * always "&lt;X&gt; is dull, &lt;target&gt; gains &lt;power/traits&gt;" and becomes a standing
     * boost. This one guards an arbitrary effect that happens once, so it is a gate rather than a
     * grant and belongs with the other gates.
     *
     * <p>Anchored, and its parser additionally requires {@code name} to be the ability's own
     * source: "If it is dull, deal it 8000 damage" (10-033L Sephiroth) is a followup about a card
     * the same sentence chose, and reading it as a self-gate would test the wrong card.
     *
     * <p>Groups: {@code name}, {@code state}, {@code effect}.
     */
    static final Pattern IF_SELF_IS_STATE_GATE = Pattern.compile(
        "(?is)^If\\s+(?<name>[^,]+?)\\s+is\\s+(?<state>dull|active|attacking),\\s+(?<effect>.+)$"
    );
    /** Matches "If your opponent controls a(n) [cond] [type], [effect]" — e.g. "a damaged Forward". */
    static final Pattern OPP_CONTROL_CARD_GATE = Pattern.compile(
        "(?is)^if\\s+your\\s+opponent\\s+controls\\s+a(?:n)?\\s+" +
        "(?<cond>damaged|dull|active|attacking|blocking)\\s+" +
        "(?<type>Forwards?|Monsters?|Backups?|Characters?),\\s+" +
        "(?<effect>.+)$"
    );
    /** Matches "If your opponent controls [N or more | any] [cond] [type], [effect]." */
    static final Pattern IF_OPP_CONTROLS_N_OR_MORE_COND_TYPE_GATE = Pattern.compile(
        "(?i)^[Ii]f\\s+your\\s+opponent\\s+controls\\s+(?:(?<count>\\d+)\\s+or\\s+more|any)\\s+" +
        "(?<cond>dull|damaged|active|attacking|blocking)\\s+" +
        "(?<type>Forwards?|Monsters?|Backups?|Characters?),\\s+" +
        "(?<effect>.+)$"
    );
    /**
     * Matches "if you have no cards in your hand, [effect]" — 30-018C Blue Mage.
     * <ul>
     *   <li>Group {@code effect} — what it guards, which has to parse whole</li>
     * </ul>
     */
    static final Pattern IF_SELF_EMPTY_HAND_GATE = Pattern.compile(
        "(?i)^if\\s+you\\s+have\\s+no\\s+cards\\s+in\\s+your\\s+hand,\\s*(?<effect>\\S.*?)\\s*$",
        Pattern.DOTALL
    );

    /**
     * "if each player has no cards in their hands, [effect]" (15-041L Lightning) and its other
     * spelling, "if both you and your opponent have no cards in hand, [effect]" (23-023H Anima,
     * Eikon of Eikons). Both hands must be empty.
     */
    static final Pattern IF_EACH_PLAYER_EMPTY_HAND_GATE = Pattern.compile(
        "(?i)^[Ii]f\\s+(?:each\\s+player\\s+has|both\\s+you\\s+and\\s+your\\s+opponent\\s+have)\\s+" +
        "no\\s+cards?\\s+in\\s+(?:(?:their|his/her|his\\s+or\\s+her)\\s+)?hands?,\\s*(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * Matches "if there are [exactly] N [or more] different Elements among [the] [type] you
     * control, [effect]."
     *
     * <p>Both comparators are printed and they do not mean the same thing — 22-111L Raegen wants
     * three or more, 19-037R Wol wants exactly three and stops qualifying at four — so which one
     * was written is captured rather than assumed. Group {@code exactly} is non-null for the exact
     * reading; {@code mine} and {@code minm} carry the count of whichever branch matched, since a
     * named group cannot be spelled twice in one pattern.
     *
     * <p>The optional "the" ahead of the type is 23-047H Tyro's wording ("among the Backups you
     * control"); every other printing elides it.
     */
    static final Pattern IF_N_DIFF_ELEMENTS_AMONG = Pattern.compile(
        "(?is)^if\\s+there\\s+are\\s+" +
        "(?:(?<exactly>exactly)\\s+(?<mine>\\d+)|(?<minm>\\d+)\\s+or\\s+more)" +
        "\\s+different\\s+Elements?\\s+among\\s+(?:the\\s+)?" +
        "(?<type>Forwards?|Backups?|Characters?|Monsters?)\\s+you\\s+control[,.]?\\s+(?<effect>.+)$"
    );
    /**
     * "If the cost to use this ability was paid with CP of N or more different Elements, &lt;effect&gt;"
     * — 27-062L Krile (XIV), the only printing. Groups {@code min}, {@code effect}.
     */
    static final Pattern IF_ABILITY_PAID_WITH_N_ELEMENTS = Pattern.compile(
        "(?is)^if\\s+the\\s+cost\\s+to\\s+use\\s+this\\s+ability\\s+was\\s+paid\\s+with\\s+CP\\s+of\\s+" +
        "(?<min>\\d+)\\s+or\\s+more\\s+different\\s+Elements,\\s+(?<effect>.+)$"
    );
    /** Matches "If you have cast N or more cards this turn, &lt;effect&gt;". */
    static final Pattern IF_CAST_AT_LEAST = Pattern.compile(
        "(?is)^if\\s+you\\s+have\\s+cast\\s+(?<min>\\d+)\\s+or\\s+more\\s+cards?\\s+this\\s+turn,\\s+(?<effect>.+)$"
    );
    /**
     * The same condition stated as a <em>trailing</em> sentence over an effect that has already
     * resolved: "&lt;base&gt;. If you have cast &lt;n&gt; or more cards this turn, &lt;tail&gt;."
     * — 12-039C Alexander's "Draw 1 card. … draw 2 cards instead."
     *
     * <p>{@link #IF_CAST_AT_LEAST} is anchored at the head and so only claims the printings whose
     * whole effect is the gate. This one needs a sentence in front of it, so the two are disjoint
     * and neither can take the other's text.
     *
     * <p>Read like {@link #CAST_PAYMENT_ELEMENTS_GATE}, whose shape this is: the tail is added to
     * the base, or substituted for its last clause when it ends in "instead".
     * Groups: {@code base}, {@code count}, {@code tail}.
     */
    /**
     * The cast-count condition as a <em>choose followup</em>: "Choose N X. If you have cast M or
     * more cards this turn, &lt;followup&gt;." — 12-043C White Mage, 18-113H Cid Haze and 20-052C
     * Gnash.
     *
     * <p>Located rather than matched whole, so it can be recognised at the head of a followup and
     * stripped off it — the same job {@link #CAST_PAYMENT_ELEMENT_CP_GATE_CLAUSE} does for its own
     * family, and needed here for the same reason: every followup matcher scans with
     * {@code find()}, so each of these three found its verb inside the gate clause and ran it on
     * every cast. Gnash broke a Backup whatever had been played.
     * Group: {@code count}.
     */
    static final Pattern CAST_COUNT_GATE_CLAUSE = Pattern.compile(
        "(?i)If\\s+you\\s+have\\s+cast\\s+(?<count>\\d+)\\s+or\\s+more\\s+cards?\\s+this\\s+turn,\\s+"
    );
    static final Pattern CAST_COUNT_GATE = Pattern.compile(
        "(?is)^(?<base>.+?[.!])\\s+If\\s+you\\s+have\\s+cast\\s+(?<count>\\d+)\\s+or\\s+more\\s+" +
        "cards?\\s+this\\s+turn,\\s+(?<tail>.+?)\\s*$"
    );
    /**
     * Matches the two-branch element conditional on a cost discard:
     * "If the discarded card is of Elem1 Element, [eff1]. If the discarded card is of Elem2 Element, [eff2]."
     * Groups: {@code elem1}, {@code eff1}, {@code elem2}, {@code eff2}.
     */
    static final Pattern DISCARD_CONDITIONAL_ELEMENT = Pattern.compile(
        "(?i)If\\s+the\\s+discarded\\s+card\\s+is\\s+of\\s+(?<elem1>\\w+)\\s+Element\\s*,\\s*" +
        "(?<eff1>.+?)\\s+" +
        "If\\s+the\\s+discarded\\s+card\\s+is\\s+of\\s+(?<elem2>\\w+)\\s+Element\\s*,\\s*" +
        "(?<eff2>.+)$",
        Pattern.DOTALL
    );
    /**
     * Matches the single-branch, additive-only variant of the discard-element conditional:
     * "If the discarded card is of Elem Element, also &lt;effect&gt;." Unlike
     * {@link #DISCARD_CONDITIONAL_ELEMENT} (two branches covering the whole ability), this
     * appears as a lone secondary clause tacked on after another cost effect (e.g.
     * "Choose 3 cards in your opponent's Break Zone. Remove them from the game. If the discarded
     * card is of Water Element, also draw 1 card, then discard 1 card.") and only ever grants a
     * bonus — there is no "otherwise" branch.
     */
    static final Pattern DISCARD_CONDITIONAL_ELEMENT_SINGLE = Pattern.compile(
        "(?i)^If\\s+the\\s+discarded\\s+card\\s+is\\s+of\\s+(?<elem>\\w+)\\s+Element\\s*,\\s*" +
        "also\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * Matches the target-additive discard conditional that tacks an extra effect onto the Forward
     * the primary already chose: "If the discarded card is of Elem Element, it also loses all its
     * abilities until the end of the turn." (The "it/they" pronoun refers back to the chosen target,
     * so the effect is applied to {@link GameContext#lastChosenTargets()} rather than re-selected.)
     */
    static final Pattern DISCARD_CONDITIONAL_TARGET_LOSE_ABILITIES = Pattern.compile(
        "(?i)^If\\s+the\\s+discarded\\s+card\\s+is\\s+of\\s+(?<elem>\\w+)\\s+Element\\s*,\\s*" +
        "(?:it|they)\\s+(?:also\\s+)?loses?\\s+all\\s+(?:its|their)\\s+abilities\\s+" +
        "until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn[.!]?$");
    /**
     * Matches the "instead" (replacement) discard conditional on a self power boost:
     * "[Self] gains +A power until the end of the turn. If the discarded card is a Card Name X,
     * [Self] gains +B power until the end of the turn instead." Applies the boosted (alt) branch
     * when the cost-discarded card is named X, otherwise the base branch — never both.
     */
    static final Pattern DISCARD_CONDITIONAL_SELF_BOOST_INSTEAD = Pattern.compile(
        "(?is)^(?<primary>.+?\\s+gains?\\s+\\+\\d+\\s+power\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn)\\.\\s+" +
        "If\\s+the\\s+discarded\\s+card\\s+is\\s+(?:a\\s+)?Card\\s+Name\\s+(?<name>.+?)\\s*,\\s*" +
        "(?<alt>.+?\\s+gains?\\s+\\+\\d+\\s+power\\s+until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn)\\s+instead[.!]?$");
    /**
     * Matches the no-target additive discard conditional gated on a Multi-Element discard:
     * "draw A card(s), then discard B card(s) from your hand. If the discarded card is a
     * Multi-Element card, draw C card(s), then discard D card(s) from your hand." (Corsair) —
     * repeats the draw/discard only when the first discard was a Multi-Element card.
     */
    static final Pattern DRAW_DISCARD_IF_MULTI_ELEMENT = Pattern.compile(
        "(?i)^draw\\s+(?<d1>\\d+)\\s+cards?,\\s+then\\s+discard\\s+(?<x1>\\d+)\\s+cards?\\s+from\\s+your\\s+hand\\.\\s+" +
        "If\\s+the\\s+discarded\\s+card\\s+is\\s+a\\s+Multi-Element\\s+card,\\s+" +
        "draw\\s+(?<d2>\\d+)\\s+cards?,\\s+then\\s+discard\\s+(?<x2>\\d+)\\s+cards?\\s+from\\s+your\\s+hand[.!]?$");
    /**
     * Matches the two-branch Category conditional on an <em>effect</em> discard:
     * "discard N card(s) from your hand. If the discarded card is [not] a Category X card, [effA].
     * If the discarded card is [not] a Category X card, [effB]." (11-121C Porom).
     *
     * <p>Unlike {@link #DISCARD_CONDITIONAL_ELEMENT}, the discard the branches read is part of this
     * same ability rather than its cost, so the pattern has to claim the discard too — left to the
     * sentence splitter, the opening sentence resolved alone as a plain discard and both branches
     * were dropped in silence.
     *
     * <p>Anchored end to end and matched whole: the branches are the point of the ability, and half
     * of it read on its own is a strictly different card. The parser additionally requires the two
     * branches to name the same Category and to disagree on the negation, so a text that only looks
     * like this shape falls through unread rather than resolving to a coin flip.
     *
     * <p>Groups: {@code count}, {@code neg1}/{@code cat1}/{@code eff1}, {@code neg2}/{@code cat2}/{@code eff2}.
     */
    static final Pattern DISCARD_CONDITIONAL_CATEGORY_BRANCHES = Pattern.compile(
        "(?is)^discard\\s+(?<count>\\d+)\\s+cards?\\s+from\\s+your\\s+hand\\.\\s+" +
        "If\\s+the\\s+discarded\\s+card\\s+is\\s+(?<neg1>not\\s+)?an?\\s+Category\\s+(?<cat1>\\S+)\\s+card\\s*,\\s*" +
        "(?<eff1>.+?)\\.\\s+" +
        "If\\s+the\\s+discarded\\s+card\\s+is\\s+(?<neg2>not\\s+)?an?\\s+Category\\s+(?<cat2>\\S+)\\s+card\\s*,\\s*" +
        "(?<eff2>.+?)[.!]?\\s*$");
    /**
     * "&lt;effect that discards&gt;. If the discarded card is Category X, [also] &lt;effect&gt;." —
     * 20-113R Porom's "draw 1 card, then discard 1 card. If the discarded card is Category IV,
     * also gain 《C》." Anchored end to end; the one-sided sibling of
     * {@link #DISCARD_CONDITIONAL_CATEGORY_BRANCHES}. Groups: {@code head}, {@code cat}, {@code eff}.
     */
    /**
     * "&lt;effect&gt;. If the discarded card is a Category X card, &lt;effect&gt;." where the card was
     * discarded before this text — 30-008C Zidane's "When you do so" payoff, "draw 1 card. If the
     * discarded card is a Category IX card, until the end of the turn, Zidane also gains +3000 power
     * and Haste." The head is one sentence; anchored end to end. Groups: {@code head}, {@code cat},
     * {@code eff}.
     */
    static final Pattern EFFECT_THEN_IF_DISCARDED_CATEGORY = Pattern.compile(
        "(?is)^(?<head>[^.]+[.!])\\s+" +
        "If\\s+the\\s+discarded\\s+card\\s+is\\s+(?:an?\\s+)?Category\\s+(?<cat>\\S+?)(?:\\s+card)?\\s*,\\s*" +
        "(?:also\\s+)?(?<eff>[^.]+?)[.!]?\\s*$");

    static final Pattern DISCARD_THEN_IF_DISCARDED_CATEGORY = Pattern.compile(
        "(?is)^(?<head>.*\\bdiscard\\s+1\\s+card\\b[^.]*[.!])\\s+" +
        "If\\s+the\\s+discarded\\s+card\\s+is\\s+(?:an?\\s+)?Category\\s+(?<cat>\\S+?)(?:\\s+card)?\\s*,\\s*" +
        "(?:also\\s+)?(?<eff>[^.]+?)[.!]?\\s*$");
    /**
     * "&lt;effect that discards 1 card&gt;. If the discarded card is a Summon, &lt;effect&gt;." —
     * 28-113R Leonora, whose payoff runs two sentences ("your opponent selects 1 Forward they
     * control. Put it into the Break Zone."). The card-type sibling of
     * {@link #DISCARD_THEN_IF_DISCARDED_CATEGORY}; anchored end to end. Also its delayed form,
     * "When you discard a Forward by this effect, &lt;effect&gt;." (20-112C Frimelda), whose payoff
     * goes on the Stack as its own ability once the discard has happened. Groups: {@code head},
     * {@code type} (the "If" form) or {@code when} with {@code type2}, {@code eff}.
     */
    static final Pattern DISCARD_THEN_IF_DISCARDED_TYPE = Pattern.compile(
        "(?is)^(?<head>[^.]*\\bdiscard\\s+1\\s+card\\b[^.]*[.!])\\s+" +
        "(?:If\\s+the\\s+discarded\\s+card\\s+is\\s+an?\\s+(?<type>Forward|Backup|Summon|Monster)" +
        "|(?<when>When)\\s+you\\s+discard\\s+an?\\s+(?<type2>Forward|Backup|Summon|Monster)\\s+by\\s+this\\s+effect)" +
        "\\s*,\\s*(?<eff>.+?)[.!]?\\s*$");
    /**
     * "&lt;effect that discards N cards&gt;. If 1 or more discarded cards were Category X,
     * &lt;effect&gt;" — 13-088H Elle. The plural sibling of
     * {@link #DISCARD_THEN_IF_DISCARDED_CATEGORY}: any one of the cards qualifies. Anchored end to
     * end; the payoff may carry quoted sentences. Groups: {@code head}, {@code cat}, {@code eff}.
     */
    static final Pattern DISCARD_THEN_IF_ANY_DISCARDED_CATEGORY = Pattern.compile(
        "(?is)^(?<head>[^.]*\\bdiscard\\s+\\d+\\s+cards\\b[^.]*[.!])\\s+" +
        "If\\s+1\\s+or\\s+more\\s+discarded\\s+cards\\s+(?:were|are)\\s+Category\\s+(?<cat>\\S+?)\\s*,\\s*" +
        "(?<eff>.+?)\\s*$");
    /**
     * "remove [Self] from the game. If you do so, that Forward gains +N power [and &lt;traits&gt;].
     * (This effect does not end at the end of the turn.)" — 14-038H Lugae, where "that Forward" is
     * the one whose arrival fired the trigger. Anchored end to end: RemoveNamedFromGame read the
     * removal and dropped the grant. Groups: {@code name}, {@code power}, {@code traits}.
     */
    static final Pattern REMOVE_SELF_THEN_ENTERED_FORWARD_GAINS_PERMANENTLY = Pattern.compile(
        "(?i)^remove\\s+(?<name>.+?)\\s+from\\s+the\\s+game\\.\\s+If\\s+you\\s+do\\s+so,\\s+" +
        "that\\s+Forward\\s+gains\\s+\\+(?<power>\\d+)\\s+power(?:\\s+and\\s+(?<traits>[^.]+?))?\\.\\s*" +
        "\\(This\\s+effect\\s+does\\s+not\\s+end\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn\\.\\)\\s*$");
    /**
     * "Remove the top card of your deck from the game. If it's a Forward, &lt;effect&gt;" — 1-131R
     * Cait Sith. Anchored end to end: RemoveTopOfDeckFromGame took the removal under
     * {@code find()} and dropped the payoff. Groups: {@code type}, {@code eff}.
     */
    /**
     * "Remove the top card of your deck from the game. If that card's cost is N or less, you may
     * cast it without paying the cost this turn." — 12-019R Amidatelion. Anchored end to end:
     * RemoveTopOfDeckFromGame took the removal and dropped the permission. Groups: {@code cost},
     * {@code cmp}, {@code free}.
     */
    static final Pattern REMOVE_TOP_OF_DECK_THEN_IF_COST_MAY_CAST = Pattern.compile(
        "(?i)^Remove\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck\\s+from\\s+the\\s+game\\.\\s+" +
        "If\\s+that\\s+card'?s\\s+cost\\s+is\\s+(?<cost>\\d+)\\s+or\\s+(?<cmp>less|more)\\s*,\\s*" +
        "you\\s+may\\s+cast\\s+it(?<free>\\s+without\\s+paying\\s+the\\s+cost)?\\s+this\\s+turn[.!]?\\s*$");
    /**
     * "remove the top card of your deck from the game. During this game, you can cast it at any
     * time you could normally cast it." — 27-015R Bakool Ja Ja. Anchored end to end.
     */
    static final Pattern REMOVE_TOP_OF_DECK_CASTABLE_THIS_GAME = Pattern.compile(
        "(?i)^remove\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck\\s+from\\s+the\\s+game\\.\\s+" +
        "During\\s+this\\s+game,\\s+you\\s+can\\s+cast\\s+it\\s+at\\s+any\\s+time\\s+you\\s+could\\s+" +
        "normally\\s+cast\\s+it[.!]?\\s*$");
    static final Pattern REMOVE_TOP_OF_DECK_THEN_IF_ITS_TYPE = Pattern.compile(
        "(?is)^Remove\\s+the\\s+top\\s+card\\s+of\\s+your\\s+deck\\s+from\\s+the\\s+game\\.\\s+" +
        "If\\s+it'?s\\s+an?\\s+(?<type>Forward|Backup|Summon|Monster)\\s*,\\s*(?<eff>.+?)\\s*$");
    /**
     * "discard 1 card [from your hand]. If/When you do so, &lt;payoff keyed on the discarded
     * card&gt;." — 7-017H Meeth, 8-039C Time Mage, 11-125C Alchemist, 27-067C Pictomancer (XIV).
     * Anchored end to end: the sentence-splitting fallback otherwise ran the discard and dropped
     * the payoff. Group {@code payoff} still carries its {@link #SAME_COST_AS_DISCARDED} or
     * {@link #SAME_TYPE_AS_DISCARDED} phrase, filled in once the card is known.
     */
    static final Pattern DISCARD_THEN_SAME_AS_DISCARDED = Pattern.compile(
        "(?is)^discard\\s+1\\s+card(?:\\s+from\\s+your\\s+hand)?\\.\\s+(?:If|(?<when>When))\\s+you\\s+do\\s+so\\s*,\\s*" +
        "(?<payoff>.*\\bas\\s+the\\s+discarded\\s+card\\b.*?)\\s*$");
    /** "of the same cost as the discarded card", replaced by "of cost N". */
    static final Pattern SAME_COST_AS_DISCARDED = Pattern.compile(
        "(?i)\\bof\\s+the\\s+same\\s+cost\\s+as\\s+the\\s+discarded\\s+card\\b");
    /** "card of the same card type as the discarded card", replaced by the type ("Backup"). */
    static final Pattern SAME_TYPE_AS_DISCARDED = Pattern.compile(
        "(?i)\\bcard\\s+of\\s+the\\s+same\\s+card\\s+type\\s+as\\s+the\\s+discarded\\s+card\\b");
    /**
     * Matches "[Name] breaks after the attack or the block and doesn't deal any damage."
     * (Vincent 2-078R) — the source deals no damage for the rest of the battle and is broken once
     * that battle ends. Group {@code name} is checked against the ability's own source.
     */
    static final Pattern SOURCE_BREAKS_AFTER_COMBAT_NO_DAMAGE = Pattern.compile(
        "(?i)^(?<name>.+?)\\s+breaks?\\s+after\\s+the\\s+attack(?:\\s+or\\s+the\\s+block)?\\s+and\\s+" +
        "doesn'?t\\s+deal\\s+any\\s+damage[.!]?$"
    );

    // =========================================================================================
    // Field-ability grants
    // =========================================================================================
    /** Matches "All the Forwards [you control|opponent controls] gain "[ability]"." (Vayne 9-022L) */
    static final Pattern FIELD_GRANT_ABILITY_TO_FORWARDS = Pattern.compile(
        "(?i)^All\\s+the\\s+Forwards\\s+(?<who>opponent\\s+controls|you\\s+control)\\s+gains?\\s+" +
        "\"(?<ability>[^\"]+)\"[.!]?$"
    );
    /** Matches the granted ability's own trigger: "At the end of your turn, [effect]". */
    static final Pattern GRANTED_AT_END_OF_YOUR_TURN = Pattern.compile(
        "(?i)^At\\s+the\\s+end\\s+of\\s+your\\s+turn\\s*,\\s+(?<effect>.+)$",
        Pattern.DOTALL
    );
    /**
     * Matches "draw 1 card for each Forward you control. You can only draw up to N cards with this
     * ability." (Hilda 6-122H). Draws {@code min(Forwards you control, N)} — the cap is a hard limit
     * on the ability, not deck protection, so a too-small deck still mills the drawer out.
     */
    /**
     * 2-134C Horne, end to end: "Draw 1 card for each Job Moogle you control. Then, place as many
     * cards as drawn from your hand at the bottom of your deck in any order." Group {@code job}.
     * Anchored, because the bare DrawCards parser find()s "Draw 1 card" out of the front and drew a
     * flat 1 with nothing put back.
     */
    static final Pattern DRAW_PER_JOB_THEN_BOTTOM_AS_MANY = Pattern.compile(
        "(?i)^Draw\\s+1\\s+card\\s+for\\s+each\\s+Job\\s+(?<job>.+?)\\s+you\\s+control\\.\\s+" +
        "Then,\\s+place\\s+as\\s+many\\s+cards\\s+as\\s+drawn\\s+from\\s+your\\s+hand\\s+at\\s+the\\s+" +
        "bottom\\s+of\\s+your\\s+deck\\s+in\\s+any\\s+order[.!]?$"
    );

    static final Pattern DRAW_ONE_PER_FORWARD_CAPPED = Pattern.compile(
        "(?i)^draw\\s+1\\s+card\\s+for\\s+each\\s+Forward\\s+you\\s+control\\.\\s+" +
        "You\\s+can\\s+only\\s+draw\\s+up\\s+to\\s+(?<cap>\\d+)\\s+cards?\\s+with\\s+this\\s+ability[.!]?$");
    static final Pattern DISCARD_N_CARDS = Pattern.compile(
        "(?i)^discard\\s+(?<count>\\d+)\\s+cards?(?:\\s+from\\s+your\\s+hand)?[.!]?$"
    );
    /** Matches "discard N cards" at the start of an effect text (may have more text after). */
    static final Pattern DISCARD_N_CARDS_PREFIX = Pattern.compile(
        "(?i)^discard\\s+(?<count>\\d+)\\s+cards?[.!]?(?:\\s|$)"
    );
    /**
     * A duration clause. Disqualifies a text from the passive-grant guard: a passive grant is
     * always-on and never states one, so a sentence that does belongs to a mass-boost parser
     * further down the chain.
     *
     * <p>This is the gate that makes {@link ActionResolverPower#tryParseFieldPowerGrantPassive}
     * safe to answer out of {@link CardData#parseFieldPowerGrants}. Handed a bare sentence, that
     * parser accepts "All the Category XV Forwards you control gain +2000 power until the end of
     * the turn" as a grant — harmless where it is called, on whole card text, because segmentation
     * never offers it that sentence alone, but the guard offers it exactly that. Without this gate
     * the guard sits ahead of {@code tryParseAllFieldPowerBoost} and would claim 15-098C Pelna's
     * one-turn boost, 15-059C Llyud's and 14-015R Zenos' too, turning each into a no-op.
     */
    static final Pattern PASSIVE_GRANT_DISQUALIFYING_DURATION = Pattern.compile(
        "(?i)until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?(?:turn|your\\s+turn)"
    );
    /**
     * A trigger clause, disqualifying for the same reason as
     * {@link #PASSIVE_GRANT_DISQUALIFYING_DURATION}: an effect that happens on an event is an
     * auto-ability that runs once, not a grant that is continuously true. Also keeps the guard off
     * a multi-sentence text whose first sentence is a grant and whose second is a trigger.
     */
    static final Pattern PASSIVE_GRANT_DISQUALIFYING_TRIGGER = Pattern.compile(
        "(?i)\\b(?:when|whenever)\\b|\\bat\\s+the\\s+(?:beginning|end)\\s+of\\b"
    );
    /** "The [targets] you control gain +N power." — companion to CardData's bare-grant pattern. */
    static final Pattern FIELD_GRANT_BARE_PASSIVE = Pattern.compile(
        "(?i)^The\\s+(?:Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Monsters?|Characters?)\\s+" +
        "you\\s+control\\s+gains?\\s+\\+\\d+\\s+power[.!]?$"
    );
    /** "The [Job (X)] / Job X / Category Y Forwards you control gain +N power." — bracket or plain form. */
    static final Pattern FIELD_GRANT_JOB_CAT_PASSIVE = Pattern.compile(
        "(?i)^The\\s+" +
        "(?:\\[Job\\s*\\([^)]+\\)\\]|Job\\s+[A-Za-z][A-Za-z\\s''\\-]+?|" +
        "\\[Category\\s*\\([^)]+\\)\\]|Category\\s+\\S+)\\s+" +
        "(?:Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Monsters?|Characters?)\\s+" +
        "you\\s+control\\s+gains?\\s+\\+\\d+\\s+power[.!]?$"
    );
    /** "The [targets] opponent controls lose N power." — companion to CardData's opponent-debuff pattern. */
    static final Pattern FIELD_OPPONENT_DEBUFF_PASSIVE = Pattern.compile(
        "(?i)^The\\s+(?:Forwards?(?:\\s+and\\s+Monsters?)?|Backups?|Monsters?|Characters?)\\s+" +
        "(?:your\\s+)?opponent\\s+controls?\\s+loses?\\s+\\d+\\s+power[.!]?$"
    );
    /**
     * "If there are N or more cards in your Break Zone, &lt;grant&gt;" or "If you have N or more
     * Job X … in your Break Zone, &lt;grant&gt;" — a passive grant behind a Break Zone count.
     *
     * <p>The payoff must actually be a grant, and that half of the pattern is the whole point of
     * it. The condition alone used to be the entire pattern, which made this a prefix test: every
     * sentence opening this way was claimed as a passive field grant and
     * {@link ActionResolverPower#tryParseFieldPowerGrantPassive} resolves those to a
     * <em>no-op</em>, on the understanding that the engine applies them out of
     * {@code fieldPowerGrants()} instead. A sentence whose payoff is not a grant has nothing there
     * to apply, so it simply never happened: 12-029L The Emperor's opponent never discarded and
     * 13-120H Doga's free cast was never offered, both while reporting as parsed.
     *
     * <p>This is the hazard the fail-open note in CLAUDE.md describes, in its most expensive form —
     * a {@code find()} pattern that reads a condition, ignores what it governs, and answers for it
     * anyway. The grant verbs are listed rather than left open for the same reason: an unanchored
     * {@code .*} tail would put the prefix test straight back.
     */
    static final Pattern FIELD_GRANT_BZ_COND_PASSIVE = Pattern.compile(
        "(?i)^If\\s+(?:there\\s+are|you\\s+have)\\s+\\d+\\s+or\\s+more\\s+.+?\\s+in\\s+your\\s+Break\\s+Zone,"
        + ".*\\bgains?\\s+(?:\\+\\d+\\s+power|Haste|Brave|First\\s+Strike|\")"
    );
    /**
     * "If you have N or more &lt;filter&gt; in your Break Zone, &lt;effect&gt;" — a Break Zone count
     * gating an ordinary effect rather than a passive grant. 12-029L The Emperor's discard and
     * 13-120H Doga's free cast are the corpus's two.
     *
     * <p>Dispatched immediately after {@link #FIELD_GRANT_BZ_COND_PASSIVE}'s guard, which reads the
     * same opening: a grant behind this condition is applied out of {@code fieldPowerGrants()} and
     * must keep its own handling, so the grants are claimed first and only the rest reach here.
     *
     * <p>Read with {@code matches()} and both halves required, because the alternative is not a
     * missing effect but a stronger one: each payoff has a parser of its own further down the chain
     * that {@code find()}s its verb, so a gate this cannot read means the payoff runs with no
     * condition in front of it at all.
     *
     * <p>Groups: {@code count}, {@code filter} — what is being counted, read by
     * {@link ActionResolverGate#tryParseBreakZoneCountGate}; {@code effect} — what it gates.
     */
    static final Pattern BREAK_ZONE_COUNT_GATE = Pattern.compile(
        "(?is)^\\s*If\\s+(?:there\\s+are|you\\s+have)\\s+(?<count>\\d+)\\s+or\\s+more\\s+" +
        "(?<filter>.+?)\\s+in\\s+your\\s+Break\\s+Zone,\\s*(?<effect>.+?)\\s*$"
    );
    /** The four filter shapes {@link #BREAK_ZONE_COUNT_GATE} counts by; anything else declines. */
    static final Pattern BZ_GATE_FILTER_CARD_NAME = Pattern.compile("(?i)^Card\\s+Name\\s+(?<name>.+)$");
    static final Pattern BZ_GATE_FILTER_JOB       = Pattern.compile("(?i)^Job\\s+(?<job>.+)$");
    static final Pattern BZ_GATE_FILTER_TYPE      = Pattern.compile(
        "(?i)^(?:(?<elem>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?" +
        "(?<type>Forwards?|Backups?|Monsters?|Summons?|Characters?|cards?)$"
    );
    /** "Category FFBE cards" (30-095C Melo) — a type narrowed to one Category, with no Element. */
    static final Pattern BZ_GATE_FILTER_CATEGORY  = Pattern.compile(
        "(?i)^Category\\s+(?<category>\\S+)\\s+" +
        "(?<type>Forwards?|Backups?|Monsters?|Summons?|Characters?|cards?)$"
    );
    /** "If there are N or more different Elements among [type] you control, [grant]." */
    static final Pattern FIELD_GRANT_DIFF_ELEM_COND_PASSIVE = Pattern.compile(
        "(?i)^If\\s+there\\s+are\\s+\\d+\\s+or\\s+more\\s+different\\s+Elements?\\s+among\\s+" +
        "(?:Forwards?|Backups?|Characters?|Monsters?)\\s+you\\s+control[,.]"
    );

    // =========================================================================================
    // Counters on chosen Forwards; special-ability reuse
    // =========================================================================================
    /**
     * Matches "choose [up to] N Forwards. Until the end of the turn, they gain "&lt;ability&gt;"."
     * (Machinist) — grants the quoted action ability to each chosen Forward until end of turn.
     * Group {@code upto} present when "up to"; {@code count}; {@code ability} — the quoted grant text.
     */
    /**
     * "Choose 1 Forward. Until the end of the turn, it gains "This Forward cannot be chosen by EX
     * Bursts."" — 21-048L Princess Sarah. The quoted clause is a protection rather than an action
     * ability, so {@link #CHOOSE_FORWARDS_GAIN_ABILITY_EOT}'s grant cannot carry it.
     */
    /**
     * "select up to N Backups [you control]. Activate them." — 11-102C's Nyx rider and 3-061R's
     * control-gated second half, both logged "not yet implemented" while described as read.
     */
    static final Pattern SELECT_UP_TO_N_BACKUPS_ACTIVATE = Pattern.compile(
        "(?i)^select\\s+(?<upto>up\\s+to\\s+)?(?<count>\\d+)\\s+Backups?(?<own>\\s+you\\s+control)?[.]\\s+" +
        "Activate\\s+(?:them|it)[.!]?$"
    );
    static final Pattern CHOOSE_FORWARD_GAINS_CANNOT_BE_CHOSEN_BY_EX_BURSTS_EOT = Pattern.compile(
        "(?i)^Choose\\s+1\\s+Forward[.!]?\\s+Until\\s+the\\s+end\\s+of\\s+the\\s+turn,?\\s+it\\s+gains\\s+" +
        "\"This\\s+Forward\\s+cannot\\s+be\\s+chosen\\s+by\\s+EX\\s+Bursts?[.!]?\"[.!]?$"
    );
    static final Pattern CHOOSE_FORWARDS_GAIN_ABILITY_EOT = Pattern.compile(
        "(?i)^choose\\s+(?<upto>up\\s+to\\s+)?(?<count>\\d+)\\s+Forwards?[.!]?\\s+" +
        "Until\\s+the\\s+end\\s+of\\s+the\\s+turn,?\\s+(?:they|it)\\s+gains?\\s+" +
        "\"(?<ability>[^\"]+)\"[.!]?\\s*$",
        Pattern.DOTALL
    );
    /**
     * Matches "choose 1 Forward. Place 1 Petrification Counter on it …" (Medusa). The chosen Forward
     * receives a Petrification Counter; the "cannot attack or block while petrified" restriction and
     * the "《5》: Remove all Petrification Counters" ability are driven off the counter's presence
     * (see {@code MainWindow#isFieldAbilityCannotAttackOrBlock} and {@code AutoAbilityTriggers#fieldAbilityChoices}).
     */
    static final Pattern CHOOSE_FORWARD_PLACE_PETRIFICATION = Pattern.compile(
        "(?i)^choose\\s+1\\s+Forward[.!]?\\s+Place\\s+1\\s+Petrification\\s+Counter\\s+on\\s+it\\b.*",
        Pattern.DOTALL
    );
    /**
     * Matches "Remove all &lt;Name&gt; Counters from this Forward." — removes every counter of the
     * named kind from the ability's own source card (used by Medusa's granted "《5》:" ability).
     */
    static final Pattern REMOVE_ALL_COUNTERS_FROM_SELF = Pattern.compile(
        "(?i)^Remove\\s+all\\s+(?<name>.+?)\\s+Counters\\s+from\\s+this\\s+Forward[.!]?\\s*$"
    );
    /**
     * Matches "Choose 1 Forward you control. Until the end of the turn, it gains +N power[,
     * keywords] and "&lt;quoted grant&gt;" [and "&lt;quoted grant&gt;"…]. If your opponent has
     * received M points of damage or more, all the Forwards you control gain all previous
     * effects instead."
     */
    static final Pattern CHOOSE_OWN_FWD_BOOST_PROTECTIONS_OR_ALL_IF_DMG = Pattern.compile(
        "(?i)^Choose\\s+1\\s+Forward\\s+you\\s+control\\.\\s+" +
        "Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+it\\s+gains\\s+\\+(?<amount>\\d+)\\s+power" +
        "(?:,\\s*(?<traits>(?:Haste|First\\s+Strike|Brave)(?:\\s*,\\s*(?:Haste|First\\s+Strike|Brave))*))?" +
        "(?<quotes>(?:,?\\s+and\\s+\"[^\"]*\")+)\\s*\\.?\\s+" +
        "If\\s+your\\s+opponent\\s+has\\s+received\\s+(?<dmg>\\d+)\\s+points?\\s+of\\s+damage\\s+or\\s+more,\\s+" +
        "all\\s+the\\s+Forwards\\s+you\\s+control\\s+gain\\s+all\\s+(?:the\\s+)?previous\\s+effects\\s+instead\\.?\\s*$"
    );
    /**
     * Matches "Activate all the Forwards you control. Until the end of the turn, all the
     * Forwards you control gain "&lt;quoted grant&gt;" [and "&lt;quoted grant&gt;"…]."
     */
    static final Pattern ACTIVATE_ALL_OWN_FWDS_GAIN_PROTECTIONS = Pattern.compile(
        "(?i)^Activate\\s+all\\s+(?:the\\s+)?Forwards\\s+you\\s+control\\.\\s+" +
        "Until\\s+(?:the\\s+)?end\\s+of\\s+(?:the\\s+)?turn,\\s+all\\s+(?:the\\s+)?Forwards\\s+you\\s+control\\s+gain\\s+" +
        "(?<quotes>\"[^\"]*\"(?:\\s+and\\s+\"[^\"]*\")*)\\s*\\.?\\s*$"
    );
    /** Extracts the contents of each "…" quote in a quoted-grant list. */
    static final Pattern QUOTED_GRANT = Pattern.compile("\"([^\"]*)\"");
    /**
     * Matches Gogo's "Mimic": "Use 1 special ability that a Character has used this turn
     * [other than Ability Name X] without paying the cost." Captures the excluded ability name.
     */
    static final Pattern USE_SPECIAL_ABILITY_USED_THIS_TURN = Pattern.compile(
            "(?i)^Use 1 special ability that a Character has used this turn"
            + "(?:\\s+other than Ability Name (?<excluded>.+?))?"
            + "\\s+without paying the cost\\.?$");
    /**
     * Matches Libroarian 8-084R's end-of-turn ability: "add N card(s) removed by the previous effect
     * to your hand." optionally followed by "Then, if there are no more cards removed by the previous
     * effect left, put [Self] into the Break Zone."
     * <ul>
     *   <li>Group {@code count} — how many removed cards to take back</li>
     *   <li>Group {@code name}  — the card broken once none are left; absent when there is no such clause</li>
     * </ul>
     */
    static final Pattern ADD_REMOVED_BY_PREVIOUS_EFFECT_TO_HAND = Pattern.compile(
        "(?i)^add\\s+(?<count>\\d+)\\s+cards?\\s+removed\\s+by\\s+the\\s+previous\\s+effect\\s+to\\s+your\\s+hand[.!]?" +
        "(?:\\s*Then[,.]?\\s+if\\s+there\\s+(?:are|is)\\s+no\\s+more\\s+cards?\\s+removed\\s+by\\s+the\\s+previous\\s+" +
        "effect\\s+left[,.]?\\s+put\\s+(?<name>.+?)\\s+into\\s+the\\s+Break\\s+Zone[.!]?)?$",
        Pattern.DOTALL
    );
    /**
     * Matches the "cards removed by [CardName]'s ability" family, which calls back the pile a card
     * built up with its own removal ability:
     * <ul>
     *   <li>"add all the cards removed by X's ability to your hand." — Gutsco 14-010H, Cloud of Darkness B-012</li>
     *   <li>"add 1 card removed by X's ability to your hand, and put the rest of the cards into the
     *       Break Zone." — Cloud of Darkness 10-140S</li>
     *   <li>"add the card removed by X's ability to your hand." — Wind Drake 29-121R, whose removal
     *       ability takes exactly one card, so the singular definite article stands in for "1"</li>
     * </ul>
     * Group {@code all} is set for the "all the cards" form; {@code rest} for the "put the rest into
     * the Break Zone" tail; {@code name} is checked against the ability's own source.
     */
    /**
     * "Return each card removed by [Self]'s ability to its owner's hand." — 13-081H Lightning,
     * whose departure gives back everything its arrival took.
     *
     * <p>Must precede {@link #RETURN_NAMED_TO_OWNERS_HAND}, which scans with {@code find()} and has
     * no idea the phrase in front of "to its owner's hand" is a description rather than a card
     * name: it read the whole clause as a card called "each card removed by Lightning's ability"
     * and searched the field for it, logging a warning and returning nothing.
     *
     * <p>Group {@code name} — the card whose pile is being given back; its parser requires that to
     * be the ability's own source.
     */
    static final Pattern RETURN_REMOVED_BY_SOURCE_TO_OWNERS_HAND = Pattern.compile(
        "(?i)^Return\\s+(?:each|all\\s+(?:the\\s+)?)\\s*cards?\\s+removed\\s+by\\s+" +
        "(?<name>.+?)'s?\\s+abilit(?:y|ies)\\s+to\\s+(?:its|their)\\s+owner(?:'s|s')?\\s+hands?[.!]?$"
    );
    static final Pattern ADD_REMOVED_BY_SOURCE_ABILITY_TO_HAND = Pattern.compile(
        "(?i)^add\\s+(?:(?<all>all\\s+the)|1|the)\\s+cards?\\s+removed\\s+by\\s+(?<name>.+?)'s?\\s+ability\\s+" +
        "to\\s+your\\s+hand(?<rest>\\s*,?\\s*and\\s+put\\s+the\\s+rest\\s+of\\s+the\\s+cards?\\s+into\\s+" +
        "the\\s+Break\\s+Zone)?[.!]?$",
        Pattern.DOTALL
    );
    /**
     * Matches Anima 19-123H's end-of-turn compound: "remove the top card of your deck from the game.
     * Then, if there are N or more cards removed by [Self]'s ability, add them to your hand and break
     * all the Forwards opponent controls."  Parsed as one unit because the threshold counts the pile
     * <em>after</em> this turn's removal, and the payoff is gated on it.
     * <ul>
     *   <li>Group {@code removed} — how many cards this turn's removal takes off the deck</li>
     *   <li>Group {@code threshold} — the pile size that triggers the payoff</li>
     * </ul>
     */
    static final Pattern REMOVE_TOP_THEN_IF_PILE_AT_LEAST = Pattern.compile(
        "(?i)^remove\\s+the\\s+top\\s+(?:(?<removed>\\d+)\\s+cards?|card)\\s+of\\s+your\\s+deck\\s+from\\s+" +
        "(?:the\\s+)?game[.!]?\\s*Then[,.]?\\s+if\\s+there\\s+(?:are|is)\\s+(?<threshold>\\d+)\\s+or\\s+more\\s+" +
        "cards?\\s+removed\\s+by\\s+(?<name>.+?)'s?\\s+ability[,.]?\\s+add\\s+them\\s+to\\s+your\\s+hand\\s+and\\s+" +
        "break\\s+all\\s+the\\s+Forwards\\s+opponent\\s+controls[.!]?$",
        Pattern.DOTALL
    );

    // =========================================================================================
    // Break Zone play; self-benefit fragments
    // =========================================================================================
    /**
     * Matches a shield granted against the opponent's own effects — "cannot be returned to its
     * owner's hand / chosen / broken / dulled … by your opponent's Summons or abilities".
     */
    static final Pattern OWN_FORWARD_PROTECTION = Pattern.compile(
        "(?i)cannot\\s+be\\s+(?:returned\\s+to\\s+its\\s+owner's\\s+hand|chosen|broken|dulled" +
        "|removed\\s+from\\s+the\\s+game)[^.]*?\\bby\\s+your\\s+opponent's\\b");
    /**
     * Wordings that pay off the moment the ability resolves, independently of anything the
     * opponent does — a power boost, a keyword grant, or an activation.
     */
    static final Pattern IMMEDIATE_OWN_BENEFIT = Pattern.compile(
        "(?i)\\+\\d+\\s+power|\\bgains?\\s+(?:Haste|First\\s+Strike|Brave)\\b|\\bActivate\\b");
    /** Matches "play all the Card Name X from your Break Zone onto [the] field [dull]." */
    static final Pattern PLAY_ALL_FROM_BREAK_ZONE_PATTERN = Pattern.compile(
        "(?i)^play\\s+all\\s+the\\s+Card\\s+Name\\s+(?<cardname>.+?)\\s+from\\s+your\\s+Break\\s+Zone\\s+onto\\s+(?:the\\s+)?field(?:\\s+(?<dull>dull))?[.!]?$"
    );
    /**
     * Matches "play [source card name] from [your/the] Break Zone onto [the] field [dull]." A granted
     * ability says "this Forward" for the name (13-090L Ovelia).
     */
    static final Pattern PLAY_SOURCE_FROM_BREAK_ZONE = Pattern.compile(
        "(?i)^play\\s+(?<name>.+?)\\s+from\\s+(?:your\\s+|the\\s+)?Break\\s+Zone\\s+onto\\s+(?:the\\s+)?field(?:\\s+(?<dull>dull))?[.!]?$"
    );
}
