package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Promotion (Module 1, 1A5): the Operation that flips a stack card to its improved Purple-Side.
 *
 * <p>Which cards can promote, and where, is decided here and only here, so the later parts
 * (a promoted Freighter turns Factory cubes into Mobile Factories, Module 2 Bernals and
 * Colonists also promote) hook into {@link #where} and {@link #promote}.
 *
 * <p>A card that can promote is an unpromoted (Black-Side) Module 1 card - a Freighter or a
 * GW thruster - in one of the player's stacks on the map. Its dome icon names the type of
 * Colony it promotes at (1A5a); the stack must be at a Site with such a Colony (a Colony
 * dome on a Factory, {@code Site.colony}):
 * <ul>
 *   <li>{@code spectral}: a Site of the dome's spectral type (D, H, S, ...): {@code GameMap.Node.spec};</li>
 *   <li>{@code push}: a Site marked with the push icon (Earth, Venus and Mercury zones, plus Io): {@code Node.push};</li>
 *   <li>{@code submarine}: a Site with the waves icon: {@code Node.sub};</li>
 *   <li>{@code astrobiology}: a Site with the leaf icon: {@code Node.astro};</li>
 *   <li>{@code atmospheric}: a Site with the cloud icon: {@code Node.atmo}.</li>
 * </ul>
 * The Colony is the player's own, or an opponent's as a negotiated On-Site Operation (N6):
 * the owner's permission, confirmed by the active player (a Felony alternative is not modelled).
 * Promotion is permanent (1A5d): a Purple-Side card cannot be sold on the Free Market nor
 * handed to another player in a stack transfer (N3b); it can be decommissioned, and a Hand
 * card is a normal patent card again that re-enters play Black-Side up.
 */
public final class Promotion {

    private Promotion() {}

    private static GameMap map() { return GameData.get().map; }
    private static Player me(GameState g) { return g.players.get(g.current); }

    /** One card that can promote now: its stack, its place in it, the Site and why the Site qualifies. */
    public static final class Opt {
        public String key;
        public int idx;
        public String node;
        /** The card's id (both sides come from the card data). */
        public String card;
        /** The kind of Colony the Site is for this card: "H Spectral Colony", "Push Colony", ... */
        public String why;
        /** The Colony's owner when it is an opponent's (their permission is needed, N6); null for the player's own. */
        public Integer owner;
        /** Module 4 (4C7e): the different augmentations the Promotion needs, the ones present, and why it cannot be done yet (null when nothing is missing); all null outside Module 4. */
        public Integer need;
        public Integer have;
        public String block;
    }

    /** Has this card been promoted to its Purple-Side (1A5d)? */
    public static boolean isPromoted(CardInst c) {
        return c != null && c.crew == null && "p".equals(c.side);
    }

    /** The dome of an unpromoted card that has one to promote with (a Black-Side Module 1 card), or null. */
    public static CardDb.Dome domeOf(CardInst c) {
        if (c != null && Colonists.isColonist(c) && !"p".equals(c.side)) return Cards.stats(c).dome; // Module 2: a Colonist promotes at the colony of its dome (2A3)
        if (c == null || c.crew != null || !"b".equals(c.side)) return null;
        CardStats s = Cards.stats(c);
        if ("m1".equals(s.module)) return s.dome;
        return null;
    }

    /** The kind of Colony a Site is for a dome ("H Spectral Colony", "Push Colony"...), or null when it does not match (1A5a). */
    public static String colonyKind(CardDb.Dome dome, GameMap.Node site) {
        if (dome == null || site == null || !site.isSite()) return null;
        return switch (dome.k) {
            case "spectral" -> dome.spec != null && dome.spec.equals(site.spec) ? dome.spec + " Spectral Colony" : null;
            case "push" -> site.push ? "Push Colony" : null;
            case "submarine" -> site.sub ? "Submarine Colony" : null;
            case "astrobiology" -> site.astro ? "Astrobiology Colony" : null;
            case "atmospheric" -> site.atmo ? "Atmospheric Colony" : null;
            default -> null;
        };
    }

    /** A place a card can promote at: why it qualifies and whose Colony it is. */
    private record Where(String why, int owner) {}

    /**
     * Where a card with this dome promotes at {@code node}, or null: a Colony of the dome's type
     * (1A5a), whoever owns it (the owner's permission is checked by {@link #promote}).
     */
    private static Where where(GameState g, String node, CardDb.Dome dome) {
        Site site = g.sites.get(node);
        if (site != null && site.colony && site.claim != null) {
            String why = colonyKind(dome, map().node(node));
            if (why != null) return new Where(why, site.claim);
        }
        return null;
    }

    /** 2A3b: a Bernal promotes while Anchored Adjacent to a Colony of its dome type (the Colony of a Site next to it, whoever owns it); own Colonies first. */
    private static Where bernalWhere(GameState g, String node, CardDb.Dome dome, int me) {
        Where other = null;
        for (String id : map().adjacentSites(node)) {
            Site st = g.sites.get(id);
            if (st == null || !st.colony || st.claim == null) continue;
            String why = colonyKind(dome, map().node(id));
            if (why == null) continue;
            if (st.claim == me) return new Where(why, me);
            if (other == null) other = new Where(why, st.claim);
        }
        return other;
    }

    /** Module 4 (4C7e): does the Bernal at {@code node} have a Dirtside Colony of its dome type next to it? */
    private static boolean bernalOnDirtside(GameState g, Player p, String key, String node) {
        CardDb.Dome dome = Cards.stats(p.stacks.get(key).cards.get(BernalStack.indexOfCard(p.stacks.get(key).cards))).dome;
        for (String id : map().adjacentSites(node)) {
            Site st = g.sites.get(id);
            if (st == null || !st.colony || st.claim == null || colonyKind(dome, map().node(id)) == null) continue;
            if (BernalStack.isDirtsideOf(g, p.idx, key, id)) return true;
        }
        return false;
    }

    /** 2A3c: a Promoted and Anchored Bernal is a Lab - a valid promotion place for every Colonist, Freighter and GW card in its stack or at its Space. */
    public static boolean labAt(Player p, String node) {
        for (String k : BernalStack.KEYS) {
            Stack s = p.stacks.get(k);
            if (!BernalStack.isAnchored(s) || !s.node.equals(node)) continue;
            int bi = BernalStack.indexOfCard(s.cards);
            if (bi >= 0 && "p".equals(s.cards.get(bi).side)) return true;
        }
        return false;
    }

    /** A Promotion Colony of the dome's type at {@code node}, or a Lab there (2A3a, 2A3c): where a Colonist's wunderkind child may be Promoted (4C5d). */
    public static boolean promotionPlace(GameState g, Player p, String node, CardDb.Dome dome) {
        return dome != null && where(g, node, dome) != null || labAt(p, node);
    }

    /** Every unpromoted card of the current player that can promote where its stack stands (the Promotion Operation, 1A5). */
    public static List<Opt> options(GameState g) {
        List<Opt> out = new ArrayList<>();
        if (!StateOps.hasModule(g, "m1") && !StateOps.hasModule(g, "m2")) return out;
        Player p = me(g);
        for (String key : StateOps.STACKS) {
            Stack s = p.stacks.get(key);
            if (s == null || key.equals("leo")) continue;
            String node = StateOps.stackNode(p, key);
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst card = s.cards.get(i);
                Where w = null;
                if (BernalStack.isKey(key) && BernalStack.isBernalCard(card) && !"p".equals(card.side) && BernalStack.isAnchored(s)) w = bernalWhere(g, node, Cards.stats(card).dome, p.idx);
                else {
                    CardDb.Dome dome = domeOf(card);
                    if (dome == null) continue;
                    w = where(g, node, dome);
                    if (w == null && labAt(p, node)) w = new Where("Lab", p.idx); // 2A3c
                    if (w == null && Politics.treaty(g, p.idx)) { // Freedom To Roam Treaty: an opponent's Lab counts as the player's own
                        for (Player q : g.players) if (q.idx != p.idx && labAt(q, node)) { w = new Where("Lab", q.idx); break; }
                    }
                }
                if (w == null) continue;
                Opt o = new Opt();
                o.key = key;
                o.idx = i;
                o.node = node;
                o.card = s.cards.get(i).id;
                o.why = w.why();
                if (w.owner() != p.idx) o.owner = w.owner();
                Augmentations.PromoReq req = Augmentations.promotionReq(g, p, card, node); // Module 4 (4C7e)
                if (req != null) {
                    o.need = req.need();
                    o.have = req.have();
                    o.block = req.block();
                    if (o.block == null && BernalStack.isBernalCard(card) && !bernalOnDirtside(g, p, key, node)) o.block = "The Promotion Colony must be a Dirtside of the Bernal (4C7e).";
                }
                out.add(o);
            }
        }
        return out;
    }

    /**
     * Promote option {@code optIndex} of {@link #options}: the card turns to its Purple-Side for good
     * and the Operation is spent. {@code use} = "permission" when the Colony is an opponent's (N6).
     */
    public static void promote(GameState g, int optIndex, String use) { promote(g, optIndex, use, false); }

    /** {@code free}: a Prospector Colonist Colocated with the card promotes it as its free action (2C1b); the Operation stays unused. */
    public static void promote(GameState g, int optIndex, String use, boolean free) {
        if (free) Actions.requireFree(g); else Operations.requireOp(g);
        check(StateOps.hasModule(g, "m1") || StateOps.hasModule(g, "m2"), "Promotion is a Module 1 / 2 Operation (1A5).");
        Player p = me(g);
        List<Opt> opts = options(g);
        check(optIndex >= 0 && optIndex < opts.size(),
                "Promotion needs a Freighter or GW thruster on its Black-Side at a matching promotion Colony (1A5a).");
        Opt o = opts.get(optIndex);
        check(o.block == null, o.block);
        if (o.owner != null) {
            Player owner = g.players.get(o.owner);
            if (Politics.treatyAt(g, p.idx, o.node)) Dice.log(g, p.name + " promotes at " + owner.name + "'s Colony on " + map().name(o.node) + " (Freedom To Roam Treaty).");
            else {
                check("permission".equals(use), "Promoting at " + owner.name + "'s Colony needs their permission (N6).");
                Dice.log(g, owner.name + " permits " + p.name + " to use their Colony on " + map().name(o.node) + " for promotion (N6).");
            }
        }
        Stack s = p.stacks.get(o.key);
        CardInst c = s.cards.get(o.idx);
        if (o.key.equals(FreighterStack.KEY) && !FreighterStack.isFreighterCard(c)) {
            // A Cargo card with a heavier Purple-Side must still fit the Load-limit (1B3a).
            c.side = "p";
            int load = FreighterStack.load(s), limit = FreighterStack.loadLimit(s.cards);
            c.side = "b";
            check(load <= limit, "Load limit exceeded: promoted, the Cargo would weigh " + load + " Mass, the Freighter carries " + limit + " (1B3a).");
        }
        if (free) Colonists.useFree(g, p, o.node, "prospector", "a promotion");
        else Operations.done(g, "promote");
        String from = Cards.stats(c).name;
        c.side = "p";
        dropEnginesOf(s, c.uid);
        if (o.key.equals("rocket")) StateOps.syncRocketDry(p); // the Purple-Side has its own Mass
        CardStats to = Cards.stats(c);
        boolean bernal = BernalStack.isBernalCard(c);
        GameEvents.emit(g, "Promote", p.idx).put("card", c.id).put("uid", c.uid).put("deck", GameEvents.deck(c.id)).put("from", from).put("to", to.name).put("cardKind", to.kind)
                .put("kind", bernal ? "bernal" : "TW Thruster".equals(to.kind) ? "tw" : "other").put("site", o.node).put("stack", o.key).put("free", free);
        Dice.log(g, p.name + " promotes " + from + " to its Purple-Side " + to.name + " (" + to.kind + ") at the " + o.why + " on " + map().name(o.node) + (bernal ? " (2A3b: it is a Lab now and supports 2 Colonists)" : " (1A5)") + ".", null, "good");
        StateOps.cleanupStacks(g, p); // exomigration for a promoted Bernal' 2nd Colonist, ability sync
    }

    /** A built engine that uses the card (as thruster or as a chosen support) is dropped: the Purple-Side has other requirements (J1c). */
    private static void dropEnginesOf(Stack s, Integer uid) {
        if (s.engines == null || uid == null) return;
        s.engines.removeIf(e -> e.thruster == uid || e.picks.containsValue(uid) || e.picks.keySet().stream().anyMatch(k -> k.startsWith(uid + ":")));
        if (s.engines.isEmpty()) s.engines = null;
    }
}
