package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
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
            Map.entry("M2C197", List.of("glitchFree")));

    private static CardDb db() { return GameData.get().cards; }

    /** Is this stack card a Colonist (Human or Robot)? */
    public static boolean isColonist(CardInst c) {
        return c != null && c.crew == null && c.id != null && CardDb.COLONIST_DECK.equals(db().deckOf(c.id));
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
        while (count(p) < limit(g, p) && guard++ < 40) if (!exomigrate(g, p)) break;
    }

    /** One exomigration (2A6a): draw until a Human enters space. False when nothing could be drawn. */
    public static boolean exomigrate(GameState g, Player p) {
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
            CardInst c = CardInst.patent(id, robot ? "b" : "w", Operations.newUid(g));
            StateOps.bankStack(p).cards.add(c);
            Dice.log(g, "Exomigration: " + Cards.stats(c).name + " (" + Cards.stats(c).profession + ") joins " + p.name + " in " + (BernalStack.hasHome(p) ? "the Home Bernal" : "LEO") + " (2A6).", p.idx, "good");
            Politics.offerRepresentation(g, p, Politics.colonistIdeology(Cards.stats(c).ideology)); // Module 0 (O2c)
            return true;
        }
        return false;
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
        if (!robots.isEmpty()) g.colonists.addAll(Dice.shuffle(g, robots));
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
        if (isHuman(g, card)) {
            if ("murder".equals(why) || "suicide".equals(why)) {
                card.side = robotSide(card) ? "b" : "w";
                StateOps.bankStack(p).cards.add(card);
                Dice.log(g, name + " returns to " + (BernalStack.hasHome(p) ? "the Home Bernal" : "LEO") + " on its unpromoted side, without exomigration (2C2b).", p.idx, null);
            } else {
                g.colonists.add(card.id);
                Dice.log(g, name + " goes to the bottom of the Colonist queue (2C2b).", p.idx, null);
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
            if (isHuman(g, victim.card())) g.colonists.add(victim.card().id);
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
