package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Colonists (Module 2, 2A4, 2A6, 2A7b, 2B6b, 2C): the live-in employees of the Anchored Bernals.
 *
 * <p>Limit (2Ca): each Anchored Bernal allows 1 Colonist, a Promoted one (Purple-Side, {@code side == "p"}) 2. Colonists in play are the
 * Colonist cards in the player's stacks (a Robot on the map counts, a Robot in the Hand does not).
 *
 * <p>Exomigration (2A6): whenever fewer Colonists are in play than allowed, take the top card of {@code G.colonists}: a Human goes into the
 * player's Bank stack (the Home Bernal Stack when anchored, else the LEO stack), a Robot goes into the Hand and the next card follows, until a
 * Human enters space. It is automatic ({@link #refill}, called from {@code StateOps.cleanupStacks} and at the start and end of a Turn).
 * Emancipation (2A6b): when the queue is empty and a card is needed, every Robot in every Hand is discarded, one drawn at random is
 * this exomigration's Colonist, the rest are shuffled back into the queue; from then on Robots are Humans for all purposes and never
 * enter Hands ({@code GameState.emancipated}, once per game).
 *
 * <p>Losses (2C2b): a Human lost for any reason but Murder/Suicide goes to the bottom of the queue (then exomigration refills); a Human
 * decommissioned by Murder/Suicide (a Felony) returns to the Bank on its unpromoted side without exomigration; a Robot goes to the Hand.
 *
 * <p>The promoted abilities (2C4) are keyed by card id in {@link #ABILITIES}; {@link #has} tells whether a player has one in play.
 */
public final class Colonists {

    private Colonists() {}

    /** Promoted (Purple-Side) abilities that hook into the rules, by card id. */
    private static final Map<String, List<String>> ABILITIES = Map.ofEntries(
            Map.entry("M2C180", List.of("noAerobrake", "sizeSynodic2")),
            Map.entry("M2C181", List.of("finaoHalf")),
            Map.entry("M2C182", List.of("boostDouble")),
            Map.entry("M2C183", List.of("researchSearch")),
            Map.entry("M2C184", List.of("cTypeEt")),
            Map.entry("M2C185", List.of("felonyAlways")),
            Map.entry("M2C186", List.of("anarchyKeep", "sizeSynodic1")),
            Map.entry("M2C187", List.of("sizeColocated1", "airEater")),
            Map.entry("M2C188", List.of("doubleIsotope")),
            Map.entry("M2C189", List.of("bothPrivileges")),
            Map.entry("M2C190", List.of("sizeSynodicSites1")),
            Map.entry("M2C191", List.of("epicFree")),
            Map.entry("M2C192", List.of("elevatorFreighter")),
            Map.entry("M2C193", List.of("marketDouble")),
            Map.entry("M2C194", List.of("glitchFree")),
            Map.entry("M2C195", List.of("finaoHalf", "airEater")),
            Map.entry("M2C196", List.of("glitchFree")),
            Map.entry("M2C197", List.of("glitchFree")),
            // Module 4 (Exodus): the promoted spaceborns and Robots
            Map.entry("M4B258", List.of("ignoreSolar1")),
            Map.entry("M4B259", List.of("landEqual")),
            Map.entry("M4B260", List.of("contractHomeBoost")),
            Map.entry("M4B261", List.of("elevatorFree")),
            Map.entry("M4B262", List.of("implantFree")),
            Map.entry("M4B263", List.of("zombieClaim")),
            Map.entry("M4B264", List.of("homeLeoTransfer", "noAerobrake")),
            Map.entry("M4B265", List.of("fundraiseMove2")),
            Map.entry("M4B266", List.of("felonySpaceborn")),
            Map.entry("M4B267", List.of("parenthoodSpaceborn")),
            Map.entry("M4B252", List.of("treatyHere")),
            Map.entry("M4B253", List.of("marketAqua")),
            Map.entry("M4B254", List.of("insight", "finaoEpicHalf")),
            Map.entry("M4B255", List.of("glitchFree")),
            Map.entry("M4B256", List.of("landEqual", "noAerobrake")),
            Map.entry("M4B257", List.of("boostBeoBernal")));

    private static CardDb db() { return GameData.get().cards; }

    /** Is this stack card a Colonist (Human or Robot)? */
    public static boolean isColonist(CardInst c) {
        return c != null && c.crew == null && c.id != null && CardDb.isColonistDeck(db().deckOf(c.id));
    }

    public static boolean isEmancipated(GameState g) { return Boolean.TRUE.equals(g.emancipated); }

    /** A Robot Colonist card (a cogwheel), whether emancipated or not. */
    public static boolean isRobotCard(CardInst c) { return isColonist(c) && Boolean.TRUE.equals(Cards.stats(c).robot); }

    /** Is this card a Human for the rules (2C2): a Human Colonist, or a Robot once the Robots are emancipated (2A6b). */
    public static boolean isHuman(GameState g, CardInst c) {
        if (Contracts.manned(c)) return true; // the Human icon makes a contract Human (4B2d)
        return isColonist(c) && (Boolean.TRUE.equals(Cards.stats(c).human) || isEmancipated(g));
    }

    public static boolean isPromoted(CardInst c) { return isColonist(c) && "p".equals(c.side); }

    /** A Colonist of the player in play: where it is. */
    public record Held(String key, int idx, CardInst card) {}

    /** The Colonists in the player's stacks (in play). */
    public static List<Held> inPlay(Player p) {
        List<Held> out = new ArrayList<>();
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (int i = 0; i < s.cards.size(); i++) if (isColonist(s.cards.get(i))) out.add(new Held(k, i, s.cards.get(i)));
        }
        return out;
    }

    public static int count(Player p) { return inPlay(p).size(); }

    /** The number of Colonists the player's Anchored Bernals allow: 1 each, 2 for a Promoted Bernal (2Ca). */
    public static int limit(GameState g, Player p) {
        if (!StateOps.hasModule(g, "m2")) return 0;
        int n = (Futures.has(g, p, "extraColonist") ? 1 : 0) + Contracts.has(g, p, "extraColonist"); // Spacefaring Future / Decanting Network: 1 extra Colonist
        boolean always = Contracts.has(g, p, "bernalColonistLimit") > 0; // Life Support Reconfig Team: your Bernals add to the limit even unanchored
        for (String k : BernalStack.KEYS) {
            Stack s = p.stacks.get(k);
            if (!BernalStack.isAnchored(s) && !(always && s != null && BernalStack.indexOfCard(s.cards) >= 0)) continue;
            int bi = BernalStack.indexOfCard(s.cards);
            n += bi >= 0 && "p".equals(s.cards.get(bi).side) ? 2 : 1;
        }
        return n;
    }

    /** Does the player have the promoted ability {@code key} in play (a Purple-Side Colonist in one of their stacks)? */
    public static boolean has(GameState g, Player p, String key) {
        if (!StateOps.hasModule(g, "m2")) return false;
        for (Held h : inPlay(p)) if (isPromoted(h.card()) && ABILITIES.getOrDefault(h.card().id, List.of()).contains(key)) return true;
        return false;
    }

    /** Does this promoted Colonist card carry the ability {@code key}? */
    public static boolean hasKey(CardInst c, String key) { return isPromoted(c) && ABILITIES.getOrDefault(c.id, List.of()).contains(key); }

    /** Does any player other than {@code p} have the ability? */
    public static boolean hasOpponent(GameState g, Player p, String key) {
        for (Player q : g.players) if (q != p && has(g, q, key)) return true;
        return false;
    }

    /** Shipbrain (M4): cargo may be transferred between the Home Bernal and LEO; the Space on the other side of {@code node}. */
    public static String homeLeoCross(GameState g, Player p, String node) {
        check(has(g, p, "homeLeoTransfer"), "Only a promoted Shipbrain transfers cargo between the Home Bernal and LEO.");
        String home = BernalStack.homeNode(p), leo = GameData.get().map.leo;
        check(home != null, "You have no anchored Home Bernal.");
        if (node.equals(leo)) return home;
        check(node.equals(home), "Shipbrain moves cargo between the Home Bernal and LEO only.");
        return leo;
    }

    /** Singularity (M4): the Freedom To Roam Treaty is in effect at a Site / Bernal Colocated with this promoted Colonist (it stands at {@code node}, or at a Bernal the Site is a Dirtside of). */
    public static boolean treatyHere(GameState g, Player p, String node) {
        if (node == null || !StateOps.hasModule(g, "m4")) return false;
        java.util.Set<String> nodes = new java.util.HashSet<>();
        nodes.add(node);
        for (String bk : BernalStack.bernalsServing(g, p.idx, node)) nodes.add(p.stacks.get(bk).node);
        for (Held h : inPlay(p)) if (hasKey(h.card(), "treatyHere") && nodes.contains(StateOps.stackNode(p, h.key()))) return true;
        return false;
    }

    /** The Spaces Colocated with {@code node} for the player's Colonists: the Space itself and the Anchored Bernals whose Dirtside it is (2C1). */
    public static java.util.Set<String> colocatedNodes(GameState g, Player p, String node) {
        java.util.Set<String> nodes = new java.util.HashSet<>();
        nodes.add(node);
        for (String bk : BernalStack.bernalsServing(g, p.idx, node)) nodes.add(p.stacks.get(bk).node);
        return nodes;
    }

    /** Colonists of the player with the given profession Colocated with {@code node} (their stacks there, or at an Anchored Bernal it is a Dirtside of). */
    public static int colocated(GameState g, Player p, String node, String profession) {
        int n = 0;
        java.util.Set<String> nodes = new java.util.HashSet<>();
        nodes.add(node);
        for (String bk : BernalStack.bernalsServing(g, p.idx, node)) nodes.add(p.stacks.get(bk).node);
        for (Held h : inPlay(p)) {
            Stack s = p.stacks.get(h.key());
            if (!nodes.contains(StateOps.stackNode(p, h.key()))) continue;
            if (profession == null || profession.equals(Cards.stats(h.card()).profession)) n++;
        }
        return n;
    }

    /* ------------------------------------------------------------------------------------------------- exomigration (2A6) */

    /** HOOK kept for the Anchoring operation (2A5f): anchoring fills the Colonist limit by exomigration. */
    public static void afterAnchor(GameState g, Player p) { refill(g, p); }

    /** Unanchoring (2B6b): the Colonists over the new limit are discarded (the player's choice, else the cheapest to lose first). */
    public static void afterUnanchor(GameState g, Player p, String bernalKey, List<Integer> discard) { downsize(g, p, null, discard); }

    /** Exomigrate until the player has as many Colonists in play as their Anchored Bernals allow, or the queue gives nothing more (2A6). */
    public static void refill(GameState g, Player p) {
        if (!StateOps.hasModule(g, "m2") || g.colonists == null) return;
        int guard = 0;
        while (count(p) + Starship.aboard(g, p) < limit(g, p) && guard++ < 40) { // a Colonist aboard the starship still counts (4D3)
            Ex r = exomigrateFrom(g, p, null);
            if (r != Ex.DONE) break;
            if (g.pending != null && g.pending.type.startsWith("colonist")) break; // the player keeps one of several Robots first (4A6i)
        }
    }

    /** One exomigration (2A6a): draw until a Human enters space. False when nothing could be drawn (or the player must still choose a queue). */
    public static boolean exomigrate(GameState g, Player p) { return exomigrateFrom(g, p, null) == Ex.DONE; }

    /**
     * Exomigrate one Colonist straight into the player's stack {@code key} instead of the Bank (Spaceborn Political Rally: "exomigrate to isobank"); the queue is the
     * only one allowed, or the earthborn one when both are. The new Colonist's uid, or null when nothing could be drawn.
     */
    public static Integer exomigrateInto(GameState g, Player p, String key) {
        if (g.colonists == null) return null;
        Stack bank = StateOps.bankStack(p);
        int before = bank.cards.size();
        String q = null;
        if (g.spaceborn != null) {
            List<String> o = options(g, p);
            if (!o.isEmpty()) q = o.get(0);
        }
        Ex r = exomigrateFrom(g, p, q);
        if (r != Ex.DONE || bank.cards.size() <= before) return null;
        CardInst c = bank.cards.remove(bank.cards.size() - 1);
        p.stacks.get(key).cards.add(c);
        Dice.log(g, p.name + "'s new Colonist " + Cards.stats(c).name + " goes to the isobank (Spaceborn Political Rally).", p.idx, "good");
        return c.uid;
    }

    /** The result of one exomigration: a Human entered space, nothing could be drawn, or the player must choose a queue first. */
    enum Ex { DONE, NONE, ASK }

    private static Ex exomigrateFrom(GameState g, Player p, String queueChoice) { return exomigrateFrom(g, p, queueChoice, false); }

    private static Ex exomigrateFrom(GameState g, Player p, String queueChoice, boolean frozen) {
        if (g.spaceborn == null) return legacyExomigrate(g, p) ? Ex.DONE : Ex.NONE;
        String q = queueChoice;
        if (q == null) {
            List<String> opts = options(g, p);
            if (opts.isEmpty()) {          // Rank & File (4C2e): the queue the player must draw from has nothing to give
                rankAndFile(g);
                opts = options(g, p);
            }
            if (opts.isEmpty()) return Ex.NONE;
            if (opts.size() > 1) return askQueue(g, p) ? Ex.ASK : drawFrom(g, p, "earth");
            q = opts.get(0);
        }
        List<String> from = "space".equals(q) ? g.spaceborn : g.colonists;
        if (!frozen && !from.isEmpty() && Contracts.has(g, p, "deepFreeze") > 0 && !hasPending(g, "colonistFreeze", p.idx)
                && offer(g, Pending.colonistFreeze(p.idx, q, from.get(0)))) return Ex.ASK; // Deep Freeze: discard the top card first?
        return drawFrom(g, p, q);
    }

    private static boolean legacyExomigrate(GameState g, Player p) {
        for (int guard = 0; guard < 60; guard++) {
            String id;
            if (g.colonists.isEmpty()) {
                id = emancipate(g, p);
                if (id == null) return false;
            } else id = g.colonists.remove(0);
            CardInst probe = CardInst.patent(id, db().def(id).w != null ? "w" : "b", 0);
            boolean robot = Boolean.TRUE.equals(Cards.stats(probe).robot);
            if (robot && !isEmancipated(g)) {
                p.hand.add(id);
                Dice.log(g, "Exomigration: " + p.name + " receives the Robot " + Cards.stats(probe).name + " into the Hand and exomigrates again (2A6a).", p.idx, null);
                continue;
            }
            enterSpace(g, p, id, robot);
            return true;
        }
        return false;
    }

    /** A Human (or an emancipated Robot) goes into the player's Bank stack and Module 0 offers a delegate. */
    private static void enterSpace(GameState g, Player p, String id, boolean robot) {
        CardInst c = CardInst.patent(id, robot ? (Futures.has(g, p, "robotsPromoted") ? "p" : "b") : "w", Operations.newUid(g)); // Von Neumann (M4): Robots are always Promoted
        StateOps.bankStack(p).cards.add(c);
        Dice.log(g, "Exomigration: " + Cards.stats(c).name + " (" + Cards.stats(c).profession + ") joins " + p.name + " in " + (BernalStack.hasHome(p) ? "the Home Bernal" : "LEO") + " (2A6).", p.idx, "good");
        Politics.offerRepresentation(g, p, Politics.colonistIdeology(Cards.stats(c).ideology)); // Module 0 (O2c)
    }

    /* ------------------------------------------------------------------------------------------------- Module 4: two queues (4A5g, 4C1, 4C2) */

    private static CardInst probe(String id) { return CardInst.patent(id, db().def(id).w != null ? "w" : "b", 0); }

    /** Is the card with this id a Robot Colonist (M2 or M4)? */
    public static boolean isRobotId(String id) { return id != null && CardDb.isColonistDeck(db().deckOf(id)) && Boolean.TRUE.equals(Cards.stats(probe(id)).robot); }

    /** The queue a Colonist card with this id belongs to: the spaceborn queue for spaceborns and all Robots in a Module 4 game, else the one queue. */
    static List<String> queueFor(GameState g, String id) {
        if (g.spaceborn != null && (isRobotId(id) || Boolean.TRUE.equals(Cards.stats(probe(id)).spaceborn))) return g.spaceborn;
        if (g.colonists == null) g.colonists = new ArrayList<>();
        return g.colonists;
    }

    /** Game setup (2A2b, 4A5g): one shuffled Colonist queue; with Module 4 two - earthborn Humans, and spaceborns plus every Robot. */
    static void setupQueues(GameState g) {
        List<String> all = new ArrayList<>();
        for (CardDb.CardDef c : db().deck(CardDb.COLONIST_DECK)) all.add(c.id);
        if (!StateOps.hasModule(g, "m4")) { g.colonists = Dice.shuffle(g, all); return; }
        List<String> earth = new ArrayList<>(), space = new ArrayList<>();
        for (String id : all) (isRobotId(id) ? space : earth).add(id);
        for (String d : List.of("spaceborn", "m4robot")) for (CardDb.CardDef c : db().deck(d)) space.add(c.id);
        g.colonists = Dice.shuffle(g, earth);
        g.spaceborn = Dice.shuffle(g, space);
    }

    /** Is this Colonist card spaceborn for the Union (4C1): a spaceborn Human or a Robot (an emancipated Robot is Human and spaceborn)? */
    public static boolean isSpacebornCard(CardInst c) { return isColonist(c) && (Boolean.TRUE.equals(Cards.stats(c).spaceborn) || Boolean.TRUE.equals(Cards.stats(c).robot)); }

    /** A Module 4 game with two queues. */
    public static boolean twoQueues(GameState g) { return g.spaceborn != null; }

    /** Does the player own a BEO Colony now (4A7d): a Colony dome on a Site, or an Anchored Bernal away from the Home Orbits? */
    public static boolean ownsBeoColony(GameState g, Player p) {
        for (String id : StateOps.siteIds(g)) {
            com.hf4all.game.model.Site st = g.sites.get(id);
            if (st.colony && st.claim != null && st.claim == p.idx) return true;
        }
        for (String k : BernalStack.KEYS) {
            Stack b = p.stacks.get(k);
            if (BernalStack.isAnchored(b) && !BernalStack.isHomeOrbit(b.node)) return true;
        }
        return false;
    }

    /** Turn start (4C2a): note who owns a BEO Colony, for the whole Turn (a Colony built during the Turn does not count yet). */
    static void recordBeo(GameState g) {
        if (!StateOps.hasModule(g, "m4") || g.turn == null) return;
        g.turn.beo = new ArrayList<>();
        for (Player q : g.players) if (ownsBeoColony(g, q)) g.turn.beo.add(q.idx);
    }

    /** Has the player owned a BEO Colony since the Turn began (4C2a)? */
    public static boolean beoSinceTurnStart(GameState g, Player p) {
        if (g.turn != null && g.turn.beo != null) return g.turn.beo.contains(p.idx);
        return ownsBeoColony(g, p);
    }

    /** Does the player have a spaceborn Colonist in play: a spaceborn Human, or an emancipated Robot (Human and spaceborn, 4C1)? */
    public static boolean holdsSpaceborn(GameState g, Player p) {
        for (Held h : inPlay(p)) if (Boolean.TRUE.equals(Cards.stats(h.card()).spaceborn) || isEmancipated(g) && isRobotCard(h.card())) return true;
        return false;
    }

    /** Is the player in the Spacer Union (4C2d): they hold a spaceborn or a Robot, also in the Hand? Nobody once the Union is dissolved (4C2e). */
    public static boolean isUnionMember(GameState g, Player p) {
        if (g.spaceborn == null || Boolean.TRUE.equals(g.unionDissolved)) return false;
        for (Held h : inPlay(p)) if (isSpacebornCard(h.card())) return true;
        for (String id : p.hand) if (isRobotId(id)) return true;
        return false;
    }

    /** Does the spaceborn queue hold a card to draw: before emancipation a Human is needed (a queue of Robots only is exhausted, 4C2e). */
    private static boolean spaceDrawable(GameState g) {
        if (g.spaceborn.isEmpty()) return false;
        if (isEmancipated(g)) return true;
        for (String id : g.spaceborn) if (!isRobotId(id)) return true;
        return false;
    }

    /** The Union is dissolved (4C2e) - for good, or because the Robots are emancipated and one queue is empty. */
    private static boolean dissolved(GameState g) {
        return Boolean.TRUE.equals(g.unionDissolved) || isEmancipated(g) && (g.colonists.isEmpty() || g.spaceborn.isEmpty());
    }

    /**
     * The queues the player may exomigrate from now (4C2): "earth" and/or "space". Only the earthborn queue without a BEO Colony since the Turn
     * began; a Union member draws spaceborn only; once the Union is dissolved a queue that has nothing left forces the other, whatever the Colonies.
     * Empty when the queue the player must draw from has nothing to give (then Rank and File applies, 4C2e).
     */
    public static List<String> options(GameState g, Player p) {
        List<String> out = new ArrayList<>();
        if (g.spaceborn == null) return out;
        boolean earthOk = !g.colonists.isEmpty(), spaceOk = spaceDrawable(g), beo = beoSinceTurnStart(g, p);
        if (dissolved(g)) {
            if (earthOk) out.add("earth");
            if (spaceOk && (beo || !earthOk)) out.add("space");
        } else if (isUnionMember(g, p)) {
            if (spaceOk) out.add("space");
        } else if (beo) {
            if (earthOk) out.add("earth");
            if (spaceOk) out.add("space");
        } else if (earthOk) out.add("earth");
        return out;
    }

    /**
     * Rank and File (4C2e): a queue the player must draw from is empty (or holds only Robots) - the Robots are emancipated (2A6b; the Robots in all
     * Hands return to the spaceborn queue), and the Spacer Union is dissolved.
     */
    private static void rankAndFile(GameState g) {
        if (!isEmancipated(g)) {
            g.emancipated = true;
            List<String> robots = new ArrayList<>();
            for (Player q : g.players) {
                for (int i = q.hand.size() - 1; i >= 0; i--) if (isRobotId(q.hand.get(i))) robots.add(0, q.hand.remove(i));
            }
            if (!robots.isEmpty()) g.spaceborn.addAll(Dice.shuffle(g, robots));
            Dice.log(g, "RANK & FILE: a Colonist queue has nothing left - the Robots are emancipated and are Humans for all purposes from now on (2A6b, 4C2e).", null, "event");
        }
        if (!Boolean.TRUE.equals(g.unionDissolved)) {
            g.unionDissolved = true;
            Dice.log(g, "The Spacer Union is dissolved: a player may hold Colonists of both queues (4C2e).", null, "event");
        }
    }

    /** Open the queue choice for the player unless it is open already; false when it cannot be asked (no queue for pending decisions). */
    private static boolean askQueue(GameState g, Player p) {
        if (hasPending(g, "colonistQueue", p.idx)) return true;
        return offer(g, Pending.colonistQueue(p.idx));
    }

    static boolean hasPending(GameState g, String type, int pi) {
        if (g.pending != null && type.equals(g.pending.type) && g.pending.queue.get(0) == pi) return true;
        if (g.assembly != null && g.assembly.queue != null) for (Pending q : g.assembly.queue) if (type.equals(q.type) && q.queue.get(0) == pi) return true;
        return false;
    }

    /** Make the decision pending, or queue it behind the open one (promoted after the command); false when there is no queue to wait in. */
    static boolean offer(GameState g, Pending pd) {
        if (g.pending == null) { g.pending = pd; return true; }
        if (g.assembly == null) return false;
        if (g.assembly.queue == null) g.assembly.queue = new ArrayList<>();
        g.assembly.queue.add(pd);
        return true;
    }

    /** Draw from the chosen queue until a Human enters space (4C2b); several Robots drawn at once: the player keeps one (4A6i). */
    private static Ex drawFrom(GameState g, Player p, String q) {
        boolean space = "space".equals(q);
        List<String> queue = space ? g.spaceborn : g.colonists;
        List<String> robots = new ArrayList<>();
        for (int guard = 0; guard < 80 && !queue.isEmpty(); guard++) {
            String id = queue.remove(0);
            boolean robot = isRobotId(id);
            if (robot && !isEmancipated(g)) { robots.add(id); continue; }
            if (space) joinUnion(g, p);
            enterSpace(g, p, id, robot);
            if (robots.size() == 1) {
                p.hand.add(robots.get(0));
                Dice.log(g, "Exomigration: " + p.name + " receives the Robot " + Cards.stats(probe(robots.get(0))).name + " into the Hand (2A6a).", p.idx, null);
            } else if (robots.size() > 1) {
                if (offer(g, Pending.colonistRobots(p.idx, robots))) Dice.log(g, p.name + " drew " + robots.size() + " Robots in one exomigration and keeps one of them (4A6i).", p.idx, null);
                else keepRobot(g, p, robots, robots.get(0));
            }
            return Ex.DONE;
        }
        queue.addAll(robots); // nothing human came out: the Robots go back
        return Ex.NONE;
    }

    /** Joining the Spacer Union (4C2c): the first spaceborn card discards (not a Felony) every earthborn Colonist in play, to the bottom of the earthborn queue. */
    private static void joinUnion(GameState g, Player p) {
        if (Boolean.TRUE.equals(g.unionDissolved) || isUnionMember(g, p)) return;
        List<Held> earth = new ArrayList<>();
        for (Held h : inPlay(p)) if (!isSpacebornCard(h.card())) earth.add(h);
        for (int i = earth.size() - 1; i >= 0; i--) {
            Held h = earth.get(i);
            Stack st = p.stacks.get(h.key());
            CardInst c = st.cards.remove(h.idx());
            StateOps.syncFuelDry(p, h.key()); // the card's Mass leaves the stack (F2b)
            g.colonists.add(c.id);
            Dice.log(g, p.name + " discards the earthborn " + Cards.stats(c).name + " to the bottom of the earthborn queue (joining the Spacer Union, 4C2c).", p.idx, null);
        }
        Dice.log(g, p.name + " joins the Spacer Union (4C2c).", p.idx, "good");
    }

    /** The player keeps {@code keep} of the Robots drawn; the others return to the spaceborn queue, which is shuffled (4A6i). */
    private static void keepRobot(GameState g, Player p, List<String> robots, String keep) {
        List<String> rest = new ArrayList<>(robots);
        rest.remove(keep);
        p.hand.add(keep);
        g.spaceborn.addAll(rest);
        g.spaceborn = Dice.shuffle(g, g.spaceborn);
        Dice.log(g, p.name + " keeps the Robot " + Cards.stats(probe(keep)).name + " and returns " + rest.size() + " to the spaceborn queue, which is shuffled (4A6i).", p.idx, null);
    }

    /** Answer the queue choice (4C2b): exomigrate from the earthborn or the spaceborn queue, then go on filling the Colonist limit. */
    public static void resolveQueue(GameState g, String queue) {
        Pending pd = g.pending;
        check(pd != null && "colonistQueue".equals(pd.type), "No Colonist queue choice pending.");
        Player p = g.players.get(pd.queue.get(0));
        check("earth".equals(queue) || "space".equals(queue), "Choose the earthborn or the spaceborn queue.");
        check(options(g, p).contains(queue), "space".equals(queue) ? "Exomigration from the spaceborn queue needs a BEO Colony owned since the Turn began (4C2a)." : "A Spacer Union member cannot exomigrate from the earthborn queue (4C2d).");
        g.pending = null;
        if (count(p) < limit(g, p)) {
            Ex r = exomigrateFrom(g, p, queue);
            if (r == Ex.DONE && !(g.pending != null && g.pending.type.startsWith("colonist"))) refill(g, p);
        }
    }

    /** Answer Deep Freeze (M4, 4B2f): discard the top card of the queue about to be drawn from (it goes to the bottom), or not; the exomigration goes on. */
    public static void resolveFreeze(GameState g, boolean discard) {
        Pending pd = g.pending;
        check(pd != null && "colonistFreeze".equals(pd.type), "No Deep Freeze choice pending.");
        Player p = g.players.get(pd.queue.get(0));
        String q = pd.stacks.get(0);
        g.pending = null;
        List<String> from = "space".equals(q) ? g.spaceborn : g.colonists;
        if (discard && !from.isEmpty()) {
            String top = from.remove(0);
            from.add(top);
            Dice.log(g, p.name + " discards the top card of the " + ("space".equals(q) ? "spaceborn" : "earthborn") + " queue to the bottom (Deep Freeze).", p.idx, null);
        }
        if (count(p) < limit(g, p)) {
            Ex r = exomigrateFrom(g, p, q, true);
            if (r == Ex.DONE && !(g.pending != null && g.pending.type.startsWith("colonist"))) refill(g, p);
        }
    }

    /** Answer the Robot pick (4A6i): keep one of the Robots drawn, return the rest and shuffle the spaceborn queue. */
    public static void resolveRobots(GameState g, String keep) {
        Pending pd = g.pending;
        check(pd != null && "colonistRobots".equals(pd.type), "No Robot choice pending.");
        check(keep != null && pd.cards.contains(keep), "Choose one of the Robots drawn.");
        Player p = g.players.get(pd.queue.get(0));
        g.pending = null;
        keepRobot(g, p, pd.cards, keep);
        refill(g, p);
    }

    /**
     * Emancipation (2A6b): the queue is empty. Every Robot in every Hand is discarded; one of them, drawn at random, is the Colonist of this
     * exomigration, the rest are shuffled into the queue; Robots are Humans from now on. Once per game: afterwards an empty queue gives nothing.
     */
    /**
     * Uplift Future: every Robot becomes emancipated (2A6b) at once - they are Humans for all purposes and never enter a Hand. The Robots in all Hands are
     * discarded into the Colonist queue (shuffled), as the emancipation of an empty queue does.
     */
    static void emancipateAll(GameState g) {
        if (isEmancipated(g)) return;
        g.emancipated = true;
        List<String> robots = new ArrayList<>();
        for (Player q : g.players) {
            for (int i = q.hand.size() - 1; i >= 0; i--) {
                CardInst probe = CardInst.patent(q.hand.get(i), db().def(q.hand.get(i)).w != null ? "w" : "b", 0);
                if (isRobotCard(probe)) robots.add(0, q.hand.remove(i));
            }
        }
        if (g.colonists == null) g.colonists = new ArrayList<>();
        if (!robots.isEmpty()) (g.spaceborn != null ? g.spaceborn : g.colonists).addAll(Dice.shuffle(g, robots));
        Dice.log(g, "UPLIFT: every Robot is emancipated - a Human for all purposes (2A6b); the Robots in Hands return to the Colonist queue.", null, "event");
    }

    private static String emancipate(GameState g, Player p) {
        if (isEmancipated(g)) return null;
        g.emancipated = true;
        List<String> robots = new ArrayList<>();
        for (Player q : g.players) {
            for (int i = q.hand.size() - 1; i >= 0; i--) {
                CardInst probe = CardInst.patent(q.hand.get(i), db().def(q.hand.get(i)).w != null ? "w" : "b", 0);
                if (isRobotCard(probe)) robots.add(0, q.hand.remove(i));
            }
        }
        Dice.log(g, "EMANCIPATION: the Colonist queue is empty - the Robots in all Hands are discarded and, from now on, every Robot is a Human for all purposes (2A6b).", null, "event");
        if (robots.isEmpty()) return null;
        String chosen = robots.remove(Dice.nextInt(g, robots.size()));
        if (!robots.isEmpty()) g.colonists.addAll(Dice.shuffle(g, robots));
        return chosen;
    }

    /* ------------------------------------------------------------------------------------------------- losing and discarding Colonists */

    /**
     * A Colonist card was decommissioned from a stack of {@code p} (it is out of its stack already): 2C2b. {@code why}: "murder" / "suicide"
     * (a Felony): a Human returns to the Bank on its unpromoted side, without exomigration; any other loss of a Human sends it to the bottom of
     * the queue; a Robot (not emancipated) goes to the Hand.
     */
    static void lost(GameState g, Player p, CardInst card, String why) {
        String name = Cards.stats(card).name;
        card.aug = null; // Module 4 (4C6c): the augmentation chits return to the Reserve
        card.wunder = null;
        if (isHuman(g, card)) {
            if ("murder".equals(why) || "suicide".equals(why)) {
                card.side = robotSide(card) ? "b" : "w";
                StateOps.bankStack(p).cards.add(card);
                Dice.log(g, name + " returns to " + (BernalStack.hasHome(p) ? "the Home Bernal" : "LEO") + " on its unpromoted side, without exomigration (2C2b).", p.idx, null);
            } else {
                queueFor(g, card.id).add(card.id);
                Dice.log(g, name + " goes to the bottom of the " + (twoQueues(g) ? (queueFor(g, card.id) == g.spaceborn ? "spaceborn" : "earthborn") + " queue" : "Colonist queue") + " (2C2b).", p.idx, null);
            }
        } else {
            p.hand.add(card.id);
            Dice.log(g, p.name + ": the Robot " + name + " is decommissioned to the Hand.", p.idx, null);
        }
    }

    private static boolean robotSide(CardInst c) { return Boolean.TRUE.equals(Cards.stats(c).robot); }

    /** The Colonist card with this uid in the player's stacks, or null. */
    public static Held find(Player p, int uid) {
        for (Held h : inPlay(p)) if (h.card().uid != null && h.card().uid == uid) return h;
        return null;
    }

    /** Cheapest to lose first: an unpromoted Robot (it keeps its card in the Hand), then an unpromoted Human, then a promoted one. */
    private static int worth(GameState g, CardInst c) { return (isPromoted(c) ? 2 : 0) + (isHuman(g, c) ? 1 : 0); }

    /**
     * Discard Colonists down to the limit (2B6b, ET production of a Robot, 2C2b): first {@code chosen} (card uids, the player's choice), then
     * the cheapest others, never {@code keep}. A Human goes to the bottom of the queue without exomigration, a Robot to the Hand.
     */
    public static void downsize(GameState g, Player p, Integer keep, List<Integer> chosen) {
        if (!StateOps.hasModule(g, "m2")) return;
        int lim = limit(g, p);
        List<Integer> order = new ArrayList<>(chosen == null ? List.<Integer>of() : chosen);
        while (count(p) > lim) {
            Held victim = null;
            for (int uid : order) {
                Held h = find(p, uid);
                if (h != null && (keep == null || h.card().uid == null || !h.card().uid.equals(keep))) { victim = h; break; }
            }
            if (victim == null) {
                for (Held h : inPlay(p)) {
                    if (keep != null && keep.equals(h.card().uid)) continue;
                    if (victim == null || worth(g, h.card()) < worth(g, victim.card())) victim = h;
                }
            }
            if (victim == null) return;
            order.remove(victim.card().uid);
            Stack s = p.stacks.get(victim.key());
            s.cards.remove(victim.idx());
            StateOps.syncFuelDry(p, victim.key()); // the card's Mass leaves the stack (F2b)
            if (isHuman(g, victim.card())) queueFor(g, victim.card().id).add(victim.card().id);
            else p.hand.add(victim.card().id);
            Dice.log(g, p.name + " discards the Colonist " + Cards.stats(victim.card()).name + (isHuman(g, victim.card()) ? " to the bottom of the queue" : " to the Hand") + " (over the limit of " + lim + ", 2Ca).", p.idx, null);
        }
    }

    /* ------------------------------------------------------------------------------------------------- 2C4 abilities used by the rules */

    /** The size-roll modifier (negative = easier) the player's promoted Colonists give a prospect from {@code node} at Site {@code siteId} (2C4). */
    public static int sizeRollMod(GameState g, Player p, String node, String siteId) {
        if (!StateOps.hasModule(g, "m2")) return 0;
        boolean synodic = com.hf4all.game.data.GameData.get().map.node(siteId).syn != null;
        int mod = 0;
        for (Held h : inPlay(p)) {
            if (!isPromoted(h.card())) continue;
            List<String> ab = ABILITIES.getOrDefault(h.card().id, List.of());
            boolean here = node != null && node.equals(StateOps.stackNode(p, h.key()));
            if (here && ab.contains("sizeColocated1")) mod -= 1;
            if (here && synodic && ab.contains("sizeSynodic2")) mod -= 2;
            if (here && synodic && ab.contains("sizeSynodic1")) mod -= 1;
            if (synodic && ab.contains("sizeSynodicSites1")) mod -= 1;
        }
        return mod;
    }

    /** Halve a FINAO cost, dropping fractions, with a promoted Colonist that says so (2C4). */
    public static int finao(GameState g, Player p, int cost) { return has(g, p, "finaoHalf") ? cost / 2 : cost; }

    /**
     * The uid of a Colonist of the player with this profession, Colocated with {@code node} (in a stack there), that has not used its free action this Turn
     * (2C1b prospector, 2C1c industrialist), or null.
     */
    public static Integer freeUnused(GameState g, Player p, String node, String profession) {
        if (!StateOps.hasModule(g, "m2") || node == null) return null;
        for (Held h : inPlay(p)) {
            if (!node.equals(StateOps.stackNode(p, h.key())) || !profession.equals(Cards.stats(h.card()).profession)) continue;
            if (g.turn.colonistFree == null || !g.turn.colonistFree.contains(h.card().uid)) return h.card().uid;
        }
        return null;
    }

    /** Use the once-per-Turn free action of a Colocated Colonist of this profession (rule error when none is left). */
    public static void useFree(GameState g, Player p, String node, String profession, String what) {
        Integer uid = freeUnused(g, p, node, profession);
        check(uid != null, "You need " + (profession.equals("industrialist") ? "an Industrialist" : "a Prospector") + " Colonist Colocated that has not used its free action this Turn (2C1).");
        if (g.turn.colonistFree == null) g.turn.colonistFree = new ArrayList<>();
        g.turn.colonistFree.add(uid);
        GameEvents.emit(g, "ColonistFreeAction", p.idx).put("profession", profession).put("what", what).put("node", node).put("uid", uid);
        Dice.log(g, p.name + "'s " + Cards.stats(find(p, uid).card()).name + " (" + profession + ") performs " + what + " as a free action (2C1).", p.idx, null);
    }

    /* ------------------------------------------------------------------------------------------------- 2A4 Homesteading */

    /** What the player could homestead with now: Black-Side cards in the Bank, uncolonized own Factories, Colonists that may be given up. */
    public static final class HomesteadInfo {
        public record Card(String key, int idx, String name) {}
        public record Site(String site, String name) {}
        public record Who(int uid, String key, int idx, String name) {}
        public List<Card> cards = new ArrayList<>();
        public List<Site> sites = new ArrayList<>();
        public List<Who> colonists = new ArrayList<>();
    }

    public static HomesteadInfo homesteadInfo(GameState g, Player p) {
        HomesteadInfo h = new HomesteadInfo();
        if (!StateOps.hasModule(g, "m2")) return h;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null || !StateOps.atBank(p, StateOps.stackNode(p, k))) continue;
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst c = s.cards.get(i);
                if (c.crew == null && "b".equals(c.side) && !isColonist(c)) h.cards.add(new HomesteadInfo.Card(k, i, Cards.stats(c).name));
            }
        }
        for (String id : StateOps.siteIds(g)) {
            com.hf4all.game.model.Site st = g.sites.get(id);
            if (st.factory && st.claim != null && st.claim == p.idx && !st.colony) h.sites.add(new HomesteadInfo.Site(id, GameData.get().map.name(id)));
        }
        for (Held x : inPlay(p)) if (isHuman(g, x.card())) h.colonists.add(new HomesteadInfo.Who(x.card().uid, x.key(), x.idx(), Cards.stats(x.card()).name));
        return h;
    }

    /**
     * Homesteading (2A4, Operation): return a Black-Side card from your Bank (LEO or Home Bernal) to the bottom of its deck, place a Colony
     * dome on one of your uncolonized Factories, decommission one of your Colonists (not the Crew; a Robot only once emancipated) to the bottom of
     * the queue - not a Felony - and exomigrate to refill.
     */
    public static void homestead(GameState g, String key, int idx, String site, int colonistUid) { homestead(g, key, idx, site, colonistUid, false); }

    /** {@code free}: a free action of a Future (Aerostat, TNO, Seti) instead of the Operation. */
    public static void homestead(GameState g, String key, int idx, String site, int colonistUid, boolean free) {
        if (!free) Operations.requireOp(g);
        check(g.war == null || War.independent(g, g.current), "During the War of Independence only Independents may homestead.");
        Player p = g.players.get(g.current);
        check(StateOps.hasModule(g, "m2"), "Homesteading is a Module 2 Operation (2A4).");
        Stack s = StateOps.STACKS.contains(key) ? p.stacks.get(key) : null;
        check(s != null && StateOps.atBank(p, StateOps.stackNode(p, key)), "The card must be in your Bank (LEO or the Home Bernal) (2A4).");
        check(idx >= 0 && idx < s.cards.size(), "No such card.");
        CardInst c = s.cards.get(idx);
        check(c.crew == null && "b".equals(c.side) && !isColonist(c), "Homesteading returns a Black-Side card from your Bank to the bottom of its deck (2A4).");
        com.hf4all.game.model.Site st = g.sites.get(site);
        check(st != null && st.factory && st.claim != null && st.claim == p.idx && !st.colony, "Pick one of your Factories without a Colony.");
        Held h = find(p, colonistUid);
        check(h != null && isHuman(g, h.card()), "Pick one of your Colonists to give up (a Robot only after emancipation, 2A4).");
        if (!free) Operations.done(g, "homestead");
        String name = Cards.stats(c).name;
        s.cards.remove(idx);
        StateOps.returnToDeck(g, c.id);
        StateOps.syncFuelDry(p, key);
        st.colony = true;
        Dice.log(g, p.name + " homesteads " + GameData.get().map.name(site) + ": " + name + " goes to the bottom of its deck, a Colony dome is placed and a Colonist settles (2A4).", p.idx, "good");
        Held again = find(p, colonistUid);
        Actions.decommission(g, p.idx, again.key(), again.idx(), Actions.Decom.of(false, false, "homestead"));
        StateOps.cleanupStacks(g, p);
    }

    /** Are the Colonists' count and limit worth showing: a Module 2 game. */
    public static String summary(GameState g, Player p) { return count(p) + " / " + limit(g, p); }
}
