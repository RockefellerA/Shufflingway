package shufflingway.net;

public enum ActionType {

    // ── Handshake ─────────────────────────────────────────────────────────────
    HELLO,          // payload: { "version": "1.0.0", "cardChecksum": "abc123..." }
    READY,          // payload: {} — both sides ready, game can begin

    // ── Lobby / match setup ───────────────────────────────────────────────────
    DECK_LIST,      // payload: { "deckName": "...", "username": "...", "counterColor": "#rrggbb",
                    //            "serials": ["1-001H", ...] }
                    //   The sender's own deck, expanded one entry per copy and ordered by
                    //   serial — the same order getDeckCardsDetailed produces locally.
                    //   "counterColor" is the sender's chosen counter color, for the counters on
                    //   their Characters; a receiver that gets none draws them in the inverse of
                    //   its own.
    GAME_SETUP,     // payload: { "seed": <long>, "hostGoesFirst": <bool>, "debug": <bool>,
                    //            "banlist": <bool>, "format": "STANDARD" | "L3" | "L6" | "TITLE" }
                    //   Host-authored. The seed drives both decks' shuffles on both clients;
                    //   "debug" is whether the Debug menu is usable during the match; "banlist"
                    //   whether the banlist was enforced and "format" the format the decks were
                    //   chosen in, both kept for the next new game. No "format" means Standard.
                    //   From a relay server it also carries "seat": "host" | "joiner", which
                    //   client plays the host's part, and "matchId", the server's name for the game.
    DEBUG,          // payload: { "op": "spawn" | "hand" | "clearHand" | "zone" | "clearZone"
                    //                   | "counter" | "state" | "break" | "damage", ... }
                    //   A Debug-menu change, in a game whose host enabled debugging. Sides are
                    //   from the sender's seat ("p1" = the sender); the receiver flips them.
                    //   See DebugUtility.applyOp for each op's fields.
    NEW_GAME_REQUEST, // payload: {}
                    //   Mid-session: the sender wants to abandon the game in progress and start a
                    //   new one on the same connection. The receiver is asked to pick a deck.
    NEW_GAME_READY, // payload: as DECK_LIST, plus "resets": <int> — the sender's deck for the new
                    //   game, sent on Ready, as of the NEW_GAME_SETTINGS "resets" it last saw; a
                    //   Ready from before the latest reset is stale and ignored.
    NEW_GAME_CANCEL,// payload: {} — the sender backed out; both return to the game in progress.
                    //   Once both sides are Ready the host starts the new game with GAME_SETUP.
    NEW_GAME_SETTINGS, // payload: { "banlist": <bool>, "format": "...", "resets": <int> }
                    //   Host → joiner while both pick decks for a new game: the host changed the
                    //   banlist or the format. "resets" counts the times the rules were tightened
                    //   (banlist on, or a narrower format); each one voids both players' decks
                    //   and Ready.
    LOBBY_SETTINGS, // payload: { "debug": <bool>, "banlist": <bool>, "resets": <int>, "format": "..." }
                    //   Host → joiner while both wait in the lobby: the host's current match
                    //   options, sent on connect and again whenever one changes, so the joiner
                    //   can show them before Start. GAME_SETUP carries the final values.
                    //   "banlist" is whether decks breaking the banlist are refused; "format" the
                    //   format both decks must be legal in (none means Standard). "resets" counts
                    //   the times the host has tightened them; each one voids the deck either
                    //   player had chosen.
    LOBBY_READY,    // payload: { "resets": <int>, "ready": <bool> }
                    //   Joiner → host: whether the joiner has a deck confirmed, as of the
                    //   LOBBY_SETTINGS "resets" it last saw — the host ignores a stale one.
                    //   "ready": false also answers a host DECK_LIST (Start) with no deck.
    LOBBY_LIST,     // client → server: {}
                    // server → client: { "lobbies": [{ "name": "...", "creator": "...",
                    //                    "password": <bool>, "banlist": <bool>, "debug": <bool>,
                    //                    "format": "...", "state": "open|full|playing",
                    //                    "opponent": "...", "yours": <bool> }] }
                    //   Relay server only. The open lobbies this client could join: those still
                    //   waiting for a second player, on the same version and card database. A
                    //   client whose HELLO said "lobbyBrowser": true is also sent the full lobbies
                    //   and the matches being played ("state", with "opponent" the second seat),
                    //   its own lobby ("yours"), and a list while it sits in a lobby.
    LOBBY_CREATE,   // payload: { "name": "...", "password": "...", "banlist": <bool>, "debug": <bool>,
                    //            "format": "..." }
                    //   Relay server only: open a lobby and wait in it. Answered with
                    //   LOBBY_SETTINGS on success, LOBBY_ERROR otherwise. "password" may be "".
    LOBBY_JOIN,     // payload: { "name": "...", "password": "..." }
                    //   Relay server only: take the second seat in a listed lobby. Answered as
                    //   LOBBY_CREATE is.
    LOBBY_ERROR,    // payload: { "reason": "..." }
                    //   Relay server only: a LOBBY_CREATE, LOBBY_JOIN or DECK_LIST was refused.
                    //   Unlike DISCONNECT the connection stays open, so the player can try again.
    LOBBY_OPPONENT, // payload: { "username": "...", "present": <bool> }
                    //   Relay server → client: who sits opposite in the lobby. Sent to both seats
                    //   when a joiner takes the second one, and to the creator ("present": false)
                    //   when that joiner leaves before the match starts. Only to a client whose
                    //   HELLO asked for it ("lobbyNotices": true): one that did not would drop the
                    //   connection on a message it does not know.
    LOBBY_LEAVE,    // client → server: {}
                    // server → client: { "reason": "..." }
                    //   Relay server only. A client leaves its lobby without hanging up; the
                    //   server answers LOBBY_LEAVE ("reason" blank) and a fresh LOBBY_LIST. Also
                    //   sent, with a reason, to a joiner whose lobby's creator left. Only sent to,
                    //   and only sent by, a client and server that both said "lobbyBrowser" in
                    //   their HELLOs: either one without it would hang up on it.
    STATE_CHECKSUM, // payload: { "label": "...", "zones": { "host hand": "...", ... } }
                    //   Desync detection: hashes of the state both clients must agree on, one per
                    //   zone, taken at the moment the label names ("openingDeal", "turnStart:7",
                    //   "combat:3"). Each client sends its own and compares the two.

    // ── Opening hand ──────────────────────────────────────────────────────────
    KEEP_HAND,      // payload: { "order": [cardIdx, ...] }
    MULLIGAN,       // payload: { "bottomOrder": [cardIdx, ...] }

    // ── Turn flow ─────────────────────────────────────────────────────────────
    ADVANCE_PHASE,  // payload: {}

    // ── Card actions ──────────────────────────────────────────────────────────
    PLAY_CARD,      // payload: { "handIdx": n, "card": "...", "discards": [idx, ...],
                    //            "backups": [slot, ...], "backupElements": { "slot": "Fire" },
                    //            "alt": { "crystals": n,
                    //                     "dull": [{ "idx": n, "zone": "BACKUP" }, ...],
                    //                     "removeBackups": [slot, ...],
                    //                     "putToBz": [{ "idx": n, "zone": "FORWARD" }, ...],
                    //                     "bzRemovals": [idx, ...] },
                    //            "extra": { "type": "BZ_REMOVE", "crystals": n, "x": n,
                    //                       "bzRemovals": [idx, ...],
                    //                       "handDiscards": [idx, ...] } }
                    //   Indices address zones both clients hold in the same order.
                    //   "alt" is present only for a cast under one of the card's alternate costs,
                    //   and carries what that cost handed over — none of which the indices above
                    //   account for. Its presence is itself the signal: Golbez 17-140S hands
                    //   nothing over and still sends an empty object, because the receiver has to
                    //   know the cost was taken to arm the drawback paying for it. What is not a
                    //   choice (the reduced CP, the drawback itself) is read off the card at both
                    //   ends rather than sent.
                    //   "extra" is present only for a cast that paid the card's optional
                    //   surcharge, and says what that surcharge took. Its CP half is not here:
                    //   a fixed or 《X》 amount is charged through the ordinary payment dialog, so
                    //   the Backups and discards covering it are in "discards"/"backups" like any
                    //   other payment, and only the size of it ("x") travels, for the effects that
                    //   read it back. Its indices address the hand and Break Zone as they stood
                    //   when the surcharge was chosen, before the play spent anything.
                    //   "alt" and "extra" are separate offers on separate menu items, so at most
                    //   one of the two is ever present.
    LB_PLAY,        // payload: { "lbIdx": n, "card": "...", "payment": [lbIdx, ...],
                    //            "discards": [idx, ...], "backups": [slot, ...],
                    //            "backupBreaks": { "slot": "Fire" } }
                    //   A card played out of the sender's LB deck. "lbIdx" and "payment" index
                    //   that deck, which both clients load in the same order at setup and never
                    //   shuffle, so they need no flip — the same reason hand and slot indices do
                    //   not. Separate from PLAY_CARD because nothing leaves a hand: the played
                    //   card and the cards paying for it are turned face up where they sit.
    WARP_PLAY,      // payload: { "handIdx": n, "card": "...", "discards": [idx, ...],
                    //            "backups": [slot, ...], "backupElements": { "slot": "Fire" },
                    //            "backupBreaks": { "slot": "Fire" } }
                    //   A card played from hand to the sender's Removed-From-Play zone with its
                    //   Warp counters. Its own action rather than a PLAY_CARD because nothing
                    //   reaches the field: the card leaves the hand for the Warp zone, and only
                    //   arrives turns later when its last counter comes off. That arrival needs
                    //   no action of its own — both clients tick the counters at the start of
                    //   Main Phase 1, which ADVANCE_PHASE already replicates, so the card enters
                    //   on both boards from the same count without being told to.
                    //   No "alt" or "extra": nothing in the corpus prints a Warp cost alongside
                    //   an alternate cost or a surcharge, and they are separate menu items.
    PRIME,          // payload: { "slot": n, "card": "...", "discards": [idx, ...], "backups": [slot, ...],
                    //            "backupBreaks": { "slot": "Fire" }, "found": n, "chosen": "...",
                    //            "deck": [n, ...] }
                    //   The sender primed their Forward in "slot" (named "card" as a check). The
                    //   payment indices address their hand and Backup row as they stood before it.
                    //   "found" is the position, in their main deck as it stood before the search,
                    //   of the card that came out onto the Forward — -1 when the search found none,
                    //   and then "chosen" is absent. "deck" is the deck afterwards, each entry a
                    //   position in that same before-search deck. The receiver shuffles from its
                    //   own stream for this deck, as the sender did, and checks the result against
                    //   "deck"; both already hold the deck, so it reveals nothing.
    BORROWED_PLAY,  // payload: { "zone": "BREAK_ZONE"|"RFP", "own": bool, "idx": n, "card": "...",
                    //            "discards": [idx, ...], "backups": [slot, ...],
                    //            "backupElements": { "slot": "Fire" }, "backupBreaks": { "slot": "Fire" },
                    //            "extra": { … } }
                    //   A card the sender cast "as though they owned it" out of a Break Zone or a
                    //   Removed From Game zone — a permission an effect granted on both clients.
                    //   "own" says whether that zone is the sender's; "idx" is the card's place in
                    //   it and "card" its name, checked on arrival. Sent at the commit point, before
                    //   the payment spends anything, so the payment indices address the hand and
                    //   Backup row as they stood. A Summon's targets are not here: it chooses them
                    //   as it goes on the Stack, and they follow as a CHOICE of kind CHOSEN_TARGETS.
                    //   "extra" is PLAY_CARD's, present only when the cast paid the card's extra cost.
    ACTIVATE_ABILITY, // payload: { "zone": "FORWARD"|"BACKUP"|"MONSTER"|"BREAK_ZONE"|"HAND",
                    //             "idx": n, "opponentsCard": bool, "primedTop": bool, "card": "...",
                    //             "ability": n, "abilityText": "...",
                    //             "discards": [idx, ...], "backups": [slot, ...],
                    //             "bzTargets": [{ "idx": n, "zone": "FORWARD" }, ...],
                    //             "x": n, "sCost": n, "backupBreaks": { "slot": "Fire" },
                    //             "discardCosts": [[idx, ...], ...], "counterWaiver": bool }
                    //   An action ability the sender activated. "zone"/"idx" locate the card it
                    //   came off in the sender's own zones — the receiver's P2 — or, with
                    //   "opponentsCard", in their opponent's: an "each player can use this
                    //   ability" ability of one of the receiver's own cards. "primedTop" means
                    //   the top card of the primed stack in that Forward slot.
                    //   "ability" indexes the card's abilityCatalogue — printed, borrowed, granted
                    //   for the turn, Petrification removal — which both clients build from state
                    //   they hold alike; "abilityText" is checked against the entry it lands on.
                    //   What the ability costs is not sent — both ends read it off the card and
                    //   apply the same board-derived discounts — only what was handed over to pay
                    //   it: the choices settled before the payment committed. Sent from that
                    //   commit point, so the source is still where it was; the payment's later
                    //   choices follow as CHOICEs.
    DISCARD_HAND,   // payload: { "indices": [idx, ...] } — a discard with no CP: the end-phase
                    //   trim to five, and the Job card discarded to cast a card for free under a
                    //   field grant (sent just before that cast's PLAY_CARD, which has no field
                    //   for it). Replicated because it renumbers the hand.
    ATTACK,         // payload: { "zone": "FORWARD"|"MONSTER"|"BACKUP", "indices": [n, ...],
                    //            "power": n }
                    //   The sender's own attackers, so the side flips on arrival; the slot indices
                    //   do not, both clients holding each zone in the same order. More than one
                    //   index is a party attack, which is always FORWARD. "power" is the sender's
                    //   effective total, carried only so the receiver can cross-check it.
    BLOCK,          // payload: { "blocked": bool, "zone": "...", "idx": n }
                    //   The answer to an ATTACK, sent as the block is declared. When "blocked" is
                    //   false the rest is absent. How a blocker spreads its damage across a party
                    //   follows as a CHOICE of kind PARTY_DAMAGE, once the damage is dealt.
    CHOICE,         // payload: { "kind": "<ChoiceKind>", "indices": [n, ...] }
                    //   One player's answer to a decision the other is parked on while an effect
                    //   resolves. See ChoiceKind for what each kind's integers index, and which
                    //   of them flip sides on arrival: hand and slot indices do not, both clients
                    //   holding each zone in the same order, while a field code names a side.
    PRIORITY_OFFER, // payload: {}
                    //   The sender has passed priority at a phase transition and is holding the
                    //   phase open while the receiver responds. The receiver answers with a
                    //   CHOICE of kind PRIORITY_PASS, and only then does ADVANCE_PHASE follow. One that
                    //   says they acted keeps the sender in the phase, which they offer again.
                    //   It has to precede the advance rather than ride on it: a response happens
                    //   in the phase being left, so a receiver told after the fact would be acting
                    //   in the wrong one. Combat needs no equivalent — both clients run a matching
                    //   priority round there and each already knows when to hold.
    RESOLVE_STACK,  // payload: {}

    // ── Utility ───────────────────────────────────────────────────────────────
    PING,           // payload: {} or { "ack": n }
                    //   Keep-alive. In a match each client sends one every few seconds
                    //   (GameConnection.HEARTBEAT_MS). That keeps routers from forgetting the
                    //   connection, and lets the far side tell a quiet opponent from a vanished one.
                    //   The relay passes it on only to a client whose HELLO set "heartbeat"
                    //   (RemoteLobbyExchange.HEARTBEAT). It never reaches the game. In a match
                    //   that can be rejoined, "ack" is the last "seq" the sender has from the
                    //   other side, which may stop keeping the messages up to it.
    CHAT,           // payload: { "message": "..." }
    DISCONNECT,     // payload: { "reason": "...", "rejoin": "refused" }
                    //   "rejoin" is set only on a server's answer to a RESUME it will not take:
                    //   the game is over or unknown, so a client stops trying to rejoin it.

    // ── Rejoining a match ─────────────────────────────────────────────────────
    // After start(), each game message a client sends carries "seq", its place in that client's
    // stream, beside "type" and "payload". The receiver delivers only the next one in order, so a
    // message sent twice across a reconnect is acted on once. See GameConnection.
    RESUME,         // payload: { "matchId": "...", "secret": "...", "seat": "host"|"joiner",
                    //            "goodbye": "..." }
                    //   Client → server, after HELLO, in place of the lobby: puts this connection
                    //   back in the seat it held. "secret" came in the match's GAME_SETUP.
                    //   "goodbye" is set by a player who left while apart: the match ends with
                    //   that reason instead, and the connection is closed.
    RESUMED,        // payload: {}
                    //   Server → client: the RESUME was taken. PEER_BACK follows once the
                    //   opponent is connected too, which may be at once.
    PEER_LOST,      // payload: { "graceMs": n }
                    //   Server → client: the opponent's connection dropped. The match is held
                    //   open for graceMs for them to come back.
    PEER_BACK,      // payload: {}
                    //   Server → client: both players are connected again. Each sends SYNC.
    SYNC            // payload: { "received": n }
                    //   Client → client: the last "seq" this client has from the other, who then
                    //   sends again everything after it.
}
