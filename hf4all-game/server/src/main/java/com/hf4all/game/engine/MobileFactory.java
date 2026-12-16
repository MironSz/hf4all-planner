package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Mobile;
import com.hf4all.game.model.MoveState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Mobile Factories (Module 1, 1B6-1B8): once a player's Freighter card is promoted (Purple-Side, in one of their
 * stacks) all their cubes on the map - the big cube (the Freighter Stack) and every small Factory cube - move like the
 * Freighter, each once per Turn (H1b), with the promoted card's characteristics.
 *
 * <p><b>Representation.</b> A small cube standing on top of its owner's Claim disk is a Factory: {@code Site.factory}
 * (as always); its movement key is {@code "mfc:<site>"}. A cube anywhere else (in space, or next to a Claim disk it is
 * not part of) is an entry of {@code Player.Stacks.mobile}: a {@link Mobile}, a Stack with no cards, stack key
 * {@code "mf:<uid>"}; it is the moving craft ({@code MoveState.craft}) of its own move. The big cube is the Freighter
 * Stack; when it is the Factory of a Claim, {@code Site.big} is set. A cube is a Factory only on top of its owner's
 * Claim disk: moving it onto / off such a Claim establishes / abandons the Factory at once (1B6c). The Exploitation
 * Track is the number of Factories of the Spectral Type (the stock price follows it, 10 with none), so it adjusts
 * by itself with {@code Site.factory}.
 *
 * <p>A cube starting a move from its Claim becomes an entry at once ({@link Mobile#origin} remembers the Claim) but
 * the Factory is abandoned only by the first step away; cancelling or ending without a step puts it back.
 *
 * <p>Interpretations: the big cube counts as a Mobile Factory for establishing / abandoning a Factory and for
 * factory-assist with itself (1E2 counts it as a Factory cube); a Mobile Factory uses itself as the Factory only on a
 * Claim with no Factory of another cube (otherwise the Site's Factory is used, with its owner's permission); a carried
 * cube is shielded from belts and flares by its carrier (not modelled) and lost with it.
 */
public final class MobileFactory {

    private MobileFactory() {}

    /** Stack-key prefix of a Mobile Factory entry. */
    public static final String ENTRY = com.hf4all.game.model.Player.Stacks.MOBILE_PREFIX;
    /** Key prefix of a Factory cube standing on its owner's Claim ({@code "mfc:<site>"}). */
    public static final String CLAIM = com.hf4all.game.model.Player.Stacks.CLAIM_CUBE_PREFIX;

    private static GameMap map() { return GameData.get().map; }
    private static Player me(GameState g) { return g.players.get(g.current); }

    public static boolean isEntryKey(String k) { return k != null && k.startsWith(ENTRY); }
    public static boolean isClaimKey(String k) { return k != null && k.startsWith(CLAIM); }
    public static boolean isCubeKey(String k) { return isEntryKey(k) || isClaimKey(k); }
    public static String siteOf(String claimKey) { return claimKey.substring(CLAIM.length()); }

    /* ------------------------------------------------------------- the promoted card */

    /** The player's promoted Freighter card in one of their stacks (1B6), or null. */
    public static CardInst promotedCard(Player p) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (FreighterStack.isFreighterCard(c) && Promotion.isPromoted(c)) return c;
        }
        return null;
    }

    /** Are the player's cubes Mobile Factories now: Module 1 and a promoted Freighter card in play (1B6)? */
    public static boolean active(GameState g, Player p) { return StateOps.hasModule(g, "m1") && promotedCard(p) != null; }

    /** The promoted Freighter card's stats (a Mobile Factory has its characteristics, 1B6a), or null. */
    public static CardStats cardStats(Player p) {
        CardInst c = promotedCard(p);
        return c == null ? null : Cards.stats(c);
    }

    /** The Mass of one cube carried as Cargo: the promoted Freighter card's (1B6a). */
    public static int cubeMass(Player p) {
        CardStats s = cardStats(p);
        return s == null ? 0 : s.massOr0();
    }

    /** Is the promoted Freighter card Operational (its Abilities, and the move of a cube, need it)? */
    public static boolean cardOperational(GameState g, Player p) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst c = s.cards.get(i);
                if (FreighterStack.isFreighterCard(c) && Promotion.isPromoted(c)) {
                    return Cards.operational(Cards.analyze(s.cards, map().zoneOf(StateOps.stackNode(p, k))), i);
                }
            }
        }
        return false;
    }

    /** Is the Ability {@code ab} of the promoted Freighter card in force (it is Operational, J2e)? */
    public static boolean abilityOn(GameState g, Player p, String ab) {
        CardStats s = cardStats(p);
        return s != null && s.ab(ab) && cardOperational(g, p);
    }

    /* ------------------------------------------------------------- the cubes */

    /** One cube of the player that may move (1B6): where it is and whether it can move now. */
    public static final class Cube {
        public String key;
        public String node;
        /** On top of its own Claim disk: a Factory. */
        public boolean onClaim;
        public boolean colony;
        public boolean moved;
        public boolean ok;
        public String why;
    }

    private static Cube cube(GameState g, String key, String node, boolean onClaim, boolean colony) {
        Cube c = new Cube();
        c.key = key;
        c.node = node;
        c.onClaim = onClaim;
        c.colony = colony;
        c.moved = StateOps.hasMoved(g, key);
        c.ok = true;
        if (colony) { c.ok = false; c.why = "its Colony is permanent (G6b, 1B6d)"; }
        else if (c.moved) { c.ok = false; c.why = "already moved this Turn (H1b)"; }
        return c;
    }

    /**
     * The player's small cubes on the map that are Mobile Factories: the Factory cubes on their own Claims, then the
     * entries off a Claim. Empty until the Freighter is promoted. (The big cube is the Freighter Stack.)
     */
    public static List<Cube> cubes(GameState g, Player p) {
        List<Cube> out = new ArrayList<>();
        if (!active(g, p)) return out;
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s.factory && s.claim != null && s.claim == p.idx && !Boolean.TRUE.equals(s.big)) out.add(cube(g, CLAIM + id, id, true, s.colony));
        }
        if (p.stacks.mobile != null) for (Mobile e : p.stacks.mobile) out.add(cube(g, e.id, e.node, false, false));
        return out;
    }

    public static Cube find(GameState g, Player p, String key) {
        for (Cube c : cubes(g, p)) if (c.key.equals(key)) return c;
        return null;
    }

    /** All the small cubes on the map as keys: Factory cubes on Claims first, then entries - without needing the card (1B7a). */
    private static List<String> smallCubeKeys(GameState g, Player p) {
        List<String> out = new ArrayList<>();
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s.factory && s.claim != null && s.claim == p.idx && !Boolean.TRUE.equals(s.big)) out.add(CLAIM + id);
        }
        if (p.stacks.mobile != null) for (Mobile e : p.stacks.mobile) out.add(e.id);
        return out;
    }

    /** Cubes that count for token VP but are not a Claim's Factory (1E2): entries, carried cubes and a big cube not on a Claim. */
    public static int tokenCubes(GameState g, Player p) {
        int n = p.stacks.mobile == null ? 0 : p.stacks.mobile.size();
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) n += s.cubesOr0();
        }
        Stack fs = p.stacks.freighter;
        if (fs != null && active(g, p) && !bigIsFactory(g, p)) n++;
        return n;
    }

    /** Is the Freighter Stack's big cube the Factory of the Claim it stands on? */
    public static boolean bigIsFactory(GameState g, Player p) {
        Stack fs = p.stacks.freighter;
        if (fs == null) return false;
        Site s = g.sites.get(fs.node);
        return s != null && Boolean.TRUE.equals(s.big) && s.claim != null && s.claim == p.idx && s.factory;
    }

    static Mobile newEntry(GameState g, Player p, String node) {
        Mobile e = Mobile.at(ENTRY + Operations.newUid(g), node);
        p.stacks.set(e.id, e);
        return e;
    }

    private static String siteName(String node) { return map().name(node); }

    /* ------------------------------------------------------------- Factory establish / abandon (1B6c) */

    /**
     * 1B6c (Modules 1+2): a Dirtside Factory cannot be abandoned if that would leave an Anchored Bernal (anyone's) with no Dirtside at all - the Bernal would
     * be unanchored. Null when the Factory may be abandoned.
     */
    static String abandonBlock(GameState g, Player p, String node) {
        if (!StateOps.hasModule(g, "m1") || !StateOps.hasModule(g, "m2")) return null;
        for (BernalStack.Dirtside d : BernalStack.dirtsides(g)) {
            if (!d.site().equals(node)) continue;
            if (BernalStack.dirtsidesOf(g, d.pi(), d.key()).size() <= 1) {
                return "this Factory is the only Dirtside of " + g.players.get(d.pi()).name + "'s " + StateOps.STACK_NAME.get(d.key()) + ": abandoning it would unanchor the Bernal (1B6c)";
            }
        }
        return null;
    }

    private static void abandonFactory(GameState g, Player p, String node, boolean bigCube) {
        Site s = g.sites.get(node);
        if (s == null || !s.factory) return;
        String spec = map().node(node).spec;
        s.factory = false;
        s.big = null;
        GameEvents.emit(g, "FactoryLost", p.idx).put("site", node).put("spec", spec).put("why", "abandoned");
        Dice.log(g, p.name + " abandons the Factory on " + siteName(node) + " (1B6c): the " + spec + " Exploitation Track drops, the " + spec + " stock price is now " +
                StateOps.stockPrice(g, spec) + ".", p.idx, null);
    }

    private static void establishFactory(GameState g, Player p, String node, boolean bigCube) {
        Site s = g.sites.get(node);
        String spec = map().node(node).spec;
        s.factory = true;
        s.big = bigCube ? Boolean.TRUE : null;
        GameEvents.emit(g, "FactoryBuilt", p.idx).put("site", node).put("spec", spec).put("how", "mobile");
        Dice.log(g, p.name + "'s " + (bigCube ? "big cube" : "Mobile Factory") + " lands on top of their Claim on " + siteName(node) + ": a Factory is established (1B6c), the " +
                spec + " stock price is now " + StateOps.stockPrice(g, spec) + ".", p.idx, "good");
    }

    private static boolean canEstablish(GameState g, Player p, String node) {
        Site s = g.sites.get(node);
        return s != null && map().isSite(node) && s.claim != null && s.claim == p.idx && !s.factory;
    }

    /* ------------------------------------------------------------- moving (1B6) */

    /** The cube about to move from its Claim becomes an entry; a cube off a Claim already is one. Returns the entry's key. */
    static String begin(GameState g, Player p, String key) {
        if (isEntryKey(key)) return key;
        String node = siteOf(key);
        Mobile e = newEntry(g, p, node);
        e.origin = node;
        return e.id;
    }

    /** The move was cancelled before a step: a cube that started on its Claim is simply back on it. */
    static void cancelMove(GameState g, Player p, MoveState m) {
        Stack s = p.stacks.get(Movement.craftKey(m));
        if (s instanceof Mobile e && e.origin != null) p.stacks.set(e.id, null);
    }

    /** Does the moving craft stand on top of its own Claim as the Factory there (it has not left yet)? */
    static boolean isFactoryHere(GameState g, Player p, MoveState m, String node) {
        String ck = Movement.craftKey(m);
        Site s = g.sites.get(node);
        if (s == null || s.claim == null || s.claim != p.idx) return false;
        if (isEntryKey(ck)) return p.stacks.get(ck) instanceof Mobile e && node.equals(e.origin);
        return FreighterStack.KEY.equals(ck) && Boolean.TRUE.equals(s.big);
    }

    /** Why the moving craft may not lift off from {@code node} (1B6d), or null. */
    static String cannotLiftOff(GameState g, Player p, MoveState m, String node) {
        Site s = g.sites.get(node);
        if (s == null || !isFactoryHere(g, p, m, node)) return null;
        if (s.colony) return "a cube on a Claim with a Colony cannot lift off - Colonies are permanent (G6b, 1B6d)";
        return abandonBlock(g, p, node);
    }

    /** May the moving craft be its own Factory for factory-assist at {@code node}: a Claim with no Factory (1B6b)? */
    static boolean selfAssist(GameState g, Player p, String node) {
        Site s = g.sites.get(node);
        return active(g, p) && s != null && s.claim != null && !s.factory;
    }

    /** A Mobile Factory entry was set down at its Space without a move (a Space Elevator, 1B9c): on a free own Claim it is a Factory (1B6c). */
    static void arrived(GameState g, Player p, String key) {
        if (p.stacks.get(key) instanceof Mobile e && canEstablish(g, p, e.node)) {
            establishFactory(g, p, e.node, false);
            p.stacks.set(key, null);
        }
    }

    /** The craft left {@code from}: a cube that was a Factory there abandons it (1B6c). */
    static void onLeave(GameState g, Player p, String key, String from) {
        if (isEntryKey(key)) {
            if (p.stacks.get(key) instanceof Mobile e && from.equals(e.origin)) {
                e.origin = null;
                abandonFactory(g, p, from, false);
            }
        } else if (FreighterStack.KEY.equals(key) && active(g, p)) {
            Site s = g.sites.get(from);
            if (s != null && Boolean.TRUE.equals(s.big) && s.claim != null && s.claim == p.idx) abandonFactory(g, p, from, true);
        }
    }

    /**
     * The move of the craft {@code key} ended: a cube on a free own Claim establishes a Factory there, one that never left
     * its Claim is back on it (1B6c). Returns the other keys that count as moved this Turn (H1b).
     */
    static List<String> finishMove(GameState g, Player p, String key) {
        List<String> moved = new ArrayList<>();
        if (isEntryKey(key)) {
            if (!(p.stacks.get(key) instanceof Mobile e)) return moved;
            if (e.origin != null) {            // never left its Claim: still its Factory
                moved.add(CLAIM + e.origin);
                p.stacks.set(key, null);
                return moved;
            }
            if (canEstablish(g, p, e.node)) {
                establishFactory(g, p, e.node, false);
                moved.add(CLAIM + e.node);
                p.stacks.set(key, null);
            }
        } else if (FreighterStack.KEY.equals(key) && active(g, p) && p.stacks.freighter != null && canEstablish(g, p, p.stacks.freighter.node)) {
            establishFactory(g, p, p.stacks.freighter.node, true);
        }
        return moved;
    }

    /** A cube is discarded back to the player's supply (a failed Belt / flare Roll, a Hazard, Kreutz). */
    static void lose(GameState g, Player p, String key, String why) {
        if (!(p.stacks.get(key) instanceof Mobile e)) return;
        p.stacks.set(key, null);
        Dice.log(g, p.name + "'s Mobile Factory at " + siteName(e.node) + " is lost (" + why + ") and returns to their supply.", p.idx, "bad");
        if (g.booms == null) g.booms = new ArrayList<>();
        g.booms.add(new GameState.Boom(p.idx, key, e.node, "Mobile Factory", why));
    }

    /** Belt Roll of severity {@code sev} for the moving cube (H10, 1B6e): it needs the promoted card's rad-hardness. */
    static void beltRoll(GameState g, Player p, String key, int sev) {
        CardStats s = cardStats(p);
        if (s == null) return;
        if (abilityOn(g, p, "beltImmune")) return;
        if (s.radOr0() < sev) lose(g, p, key, "radiation belt");
    }

    /** Solar flare of severity {@code sev}: the player's cubes in the open (not on a Site, in LEO or the cycler, K2d) need the rad-hardness. */
    static void flare(GameState g, Player p, int sev, List<String> hits) {
        if (p.stacks.mobile == null) return;
        CardStats s = cardStats(p);
        if (s == null) return;
        boolean immune = abilityOn(g, p, "flareImmune");
        for (Mobile e : new ArrayList<>(p.stacks.mobile)) {
            GameMap.Node N = map().node(e.node);
            if (e.node.equals(map().leo) || e.node.equals(GameData.get().rules.cycler) || N.t.equals("site") || map().isPlanetBelt(e.node)) continue;
            int eff = sev + GameData.get().rules.zone(N.z).flare();
            if (!immune && s.radOr0() < eff) {
                hits.add(p.name + ": Mobile Factory");
                lose(g, p, e.id, "solar flare");
            }
        }
    }

    /** A cube standing where the Kreutz Sungrazer melts is lost with it. */
    static void melt(GameState g, Player p, String node) {
        if (p.stacks.mobile == null) return;
        for (Mobile e : new ArrayList<>(p.stacks.mobile)) if (node.equals(e.node)) lose(g, p, e.id, "kreutz sungrazer");
    }

    /** The big cube left the map (its stack dissolved, 1B2 / 1B7): if it was the Factory of a Claim, a Colony keeps the Factory (a small cube), else it is abandoned. */
    static void bigCubeGone(GameState g, Player p, String node) {
        Site s = node == null ? null : g.sites.get(node);
        if (s == null || !Boolean.TRUE.equals(s.big) || s.claim == null || s.claim != p.idx) return;
        if (s.colony) {
            s.big = null;
            Dice.log(g, p.name + "'s big cube leaves the Colony on " + siteName(node) + ": Colonies are permanent, a small cube takes its place (1B7a).", p.idx, null);
        } else abandonFactory(g, p, node, true);
    }

    /* ------------------------------------------------------------- cargo (1B6a) */

    /**
     * G1 cargo transfer of a Mobile Factory into one of the player's stacks at its Space: it is carried with the promoted
     * card's Mass (and counts against a Freighter Stack's Load-limit, 1B3a). A Factory cube on a Claim may be loaded too
     * (the Factory is abandoned) unless its Colony is permanent. LEO carries no Cargo.
     */
    public static void load(GameState g, String cubeKey, String stackKey) {
        Actions.requireFree(g);
        Player p = me(g);
        check(active(g, p), "Mobile Factories exist once your Freighter is promoted (1B6).");
        check(stackKey != null && !stackKey.equals("leo") && StateOps.STACKS.contains(stackKey), "Pick your Rocket, an Outpost or your Freighter Stack.");
        Stack dst = p.stacks.get(stackKey);
        check(dst != null, "You have no " + StateOps.STACK_NAME.get(stackKey) + ".");
        Cube c = find(g, p, cubeKey);
        check(c != null, "That is not one of your Mobile Factories.");
        check(c.node.equals(dst.node), "The Mobile Factory and the stack must be Colocated for cargo transfer (G1).");
        check(!c.colony, "A cube under a Colony is permanent: it cannot be carried (G6b, 1B6d).");
        check(!c.moved, "That Mobile Factory already moved this Turn (H1b): it cannot change Spacecraft.");
        if (c.onClaim) { String b = abandonBlock(g, p, c.node); check(b == null, b); }
        if (stackKey.equals(FreighterStack.KEY)) FreighterStack.checkLoad(dst, List.of(), 0, 0, 1);
        if (dst.glitch) {
            Actions.glitchRoll(g, p.idx, stackKey, StateOps.STACK_NAME.get(stackKey));
            if (p.stacks.get(stackKey) == null) { StateOps.cleanupStacks(g, p); return; }
            dst = p.stacks.get(stackKey);
        }
        if (c.onClaim) abandonFactory(g, p, c.node, false);
        else p.stacks.set(c.key, null);
        dst.setCubes(dst.cubesOr0() + 1);
        StateOps.syncFuelDry(p, stackKey);
        Dice.log(g, p.name + " loads a Mobile Factory as Cargo into the " + StateOps.STACK_NAME.get(stackKey) + " at " + siteName(dst.node) + " (G1, 1B6a).");
        StateOps.cleanupStacks(g, p);
    }

    /** The other way: a cube carried by the stack is set down at its Space (on top of a free own Claim it is a Factory, 1B6c). */
    public static void unload(GameState g, String stackKey) {
        Actions.requireFree(g);
        Player p = me(g);
        check(stackKey != null && StateOps.STACKS.contains(stackKey) && p.stacks.get(stackKey) != null, "Pick the stack that carries it.");
        Stack src = p.stacks.get(stackKey);
        check(src.cubesOr0() > 0, "That stack carries no Mobile Factory.");
        if (src.glitch) {
            Actions.glitchRoll(g, p.idx, stackKey, StateOps.STACK_NAME.get(stackKey));
            if (p.stacks.get(stackKey) == null) { StateOps.cleanupStacks(g, p); return; }
            src = p.stacks.get(stackKey);
            if (src.cubesOr0() == 0) { StateOps.cleanupStacks(g, p); return; }
        }
        src.setCubes(src.cubesOr0() - 1);
        Mobile e = newEntry(g, p, src.node);
        // H1b: cubes aboard a Spacecraft that moved this Turn moved with it.
        boolean carrierMoved = StateOps.hasMoved(g, stackKey);
        if (carrierMoved) StateOps.markMoved(g, e.id);
        Dice.log(g, p.name + " sets a Mobile Factory down from the " + StateOps.STACK_NAME.get(stackKey) + " at " + siteName(src.node) + " (G1, 1B6a).");
        if (canEstablish(g, p, e.node)) {
            establishFactory(g, p, e.node, false);
            p.stacks.set(e.id, null);
            if (carrierMoved) StateOps.markMoved(g, CLAIM + e.node);
        }
        StateOps.syncFuelDry(p, stackKey);
        StateOps.cleanupStacks(g, p);
    }

    /* ------------------------------------------------------------- big cube swap (1B8) */

    /**
     * 1B8, a free action: while the promoted Freighter Stack carries nothing (no cards, no FTs, no cubes: "no mass is
     * transferred"), the big cube and the small cube {@code target} ({@code "mfc:<site>"} or {@code "mf:<id>"}) trade
     * places. The Freighter Stack (the promoted card with the big cube) is now where the small cube was; the small cube
     * takes the big cube's old place, a Factory there if the big cube was the Claim's Factory (or the place is a free
     * own Claim). It does not use the Freighter's move for the Turn.
     */
    public static void swapBigCube(GameState g, String target) {
        Actions.requireFree(g);
        Player p = me(g);
        check(active(g, p), "The big cube swap needs a promoted Freighter (1B8).");
        Stack fs = p.stacks.freighter;
        check(fs != null, "You have no Freighter Stack: the big cube is not on the map (1B8).");
        check(fs.cards.size() == 1 && FreighterStack.holdsCard(fs) && fs.allFts() == 0 && fs.cubesOr0() == 0,
                "The Freighter Stack must carry no Cargo to swap its big cube (1B8: no cards - and no mass is transferred).");
        check(isCubeKey(target), "Pick one of your small cubes.");
        Cube c = null;
        for (Cube x : cubes(g, p)) if (x.key.equals(target)) c = x;
        check(c != null, "That is not one of your small cubes on the map.");
        String oldNode = fs.node, newNode = c.node;
        check(c.onClaim || !newNode.equals(oldNode), "Both cubes are on the same Space: nothing to swap.");
        boolean bigWasFactory = bigIsFactory(g, p);
        // The big cube takes the small cube's place (a Factory there stays a Factory: the Exploitation Track is unchanged).
        if (c.onClaim) g.sites.get(newNode).big = Boolean.TRUE;
        else p.stacks.set(c.key, null);
        fs.node = newNode;
        // The small cube takes the big cube's old place: the Claim's Factory if the big cube was that, else a cube there.
        if (bigWasFactory) g.sites.get(oldNode).big = null;
        else {
            Mobile e = newEntry(g, p, oldNode);
            if (canEstablish(g, p, oldNode)) { establishFactory(g, p, oldNode, false); p.stacks.set(e.id, null); }
        }
        if (!c.onClaim && canEstablish(g, p, newNode)) establishFactory(g, p, newNode, true);        Dice.log(g, p.name + " swaps the big cube at " + siteName(oldNode) + " with a small cube at " + siteName(newNode) + " (1B8): the Freighter Stack is now at " + siteName(newNode) + ".");
    }

    /** The small cubes the big cube could swap with, as cube keys (empty when the swap is impossible now). */
    public static List<String> swapTargets(GameState g, Player p) {
        List<String> out = new ArrayList<>();
        if (swapProblem(g, p) != null) return out;
        Stack fs = p.stacks.freighter;
        for (Cube c : cubes(g, p)) if (c.onClaim || !c.node.equals(fs.node)) out.add(c.key);
        return out;
    }

    /** Why the big cube swap is not possible now, or null. */
    public static String swapProblem(GameState g, Player p) {
        if (!StateOps.hasModule(g, "m1")) return "Module 1 only.";
        if (!active(g, p)) return "Needs a promoted Freighter (1B8).";
        Stack fs = p.stacks.freighter;
        if (fs == null) return "You have no Freighter Stack on the map (1B8).";
        if (fs.cards.size() != 1 || fs.allFts() != 0 || fs.cubesOr0() != 0) return "The Freighter Stack must carry no Cargo (1B8).";
        boolean any = false;
        for (Cube c : cubes(g, p)) if (c.onClaim || !c.node.equals(fs.node)) any = true;
        return any ? null : "You have no small cube to swap with (1B8).";
    }

    /* ------------------------------------------------------------- 1B7a: the promoted Freighter is decommissioned */

    /**
     * The promoted Freighter card {@code card} was decommissioned (1B7a): it is kept aside, not yet in the Hand, until the
     * player decides (see {@link #afterCleanup}). The Cargo and the big cube are dealt with by {@link FreighterStack#dissolve}.
     */
    static void freighterDecommissioned(GameState g, Player p, CardInst card) {
        p.heldFreighter = card;
        Dice.log(g, p.name + "'s promoted Freighter is decommissioned: their Mobile Factories stop moving (1B7a).", p.idx, "bad");
    }

    /**
     * After the stacks were cleaned up: a decommissioned promoted Freighter (1B7a) discards all the small cubes off a Claim,
     * except that the player may replace one of their small cubes on the map with the big cube (it becomes the Freighter
     * Stack, the promoted card stays in play) or leave the figure in the Reserves and return the card to the Hand. With no
     * small cube there is no choice; otherwise a pending decision ({@code freighterDecom}) asks the player.
     */
    static void afterCleanup(GameState g, Player p) {
        if (p.heldFreighter == null) return;
        List<String> choices = smallCubeKeys(g, p);
        if (choices.isEmpty() || (g.pending != null && !"freighterDecom".equals(g.pending.type))) {
            // Nothing to choose (or no room to ask now): the figure stays in the Reserves, the card returns to the Hand.
            finishLoss(g, p, null);
            return;
        }
        if (g.pending == null) g.pending = Pending.freighterDecom(new ArrayList<>(List.of(p.idx)), choices);
        else if (!g.pending.queue.contains(p.idx)) g.pending.queue.add(p.idx);
    }

    /** The first player of the pending decision decides: {@code choice} = one of {@code Pending.stacks}, or null / "hand" for the Hand. */
    public static void resolveFreighterDecom(GameState g, String choice) {
        Pending pd = g.pending;
        check(pd != null && "freighterDecom".equals(pd.type), "No Freighter decommission pending.");
        Player p = g.players.get(pd.queue.get(0));
        boolean hand = choice == null || choice.isEmpty() || choice.equals("hand");
        check(hand || (pd.stacks != null && pd.stacks.contains(choice)), "Choose one of your small cubes, or return the Freighter card to the Hand.");
        check(p.heldFreighter != null, "Nothing to decide.");
        finishLoss(g, p, hand ? null : choice);
        pd.queue.remove(0);
        if (pd.queue.isEmpty()) g.pending = null;
        else pd.stacks = smallCubeKeys(g, g.players.get(pd.queue.get(0)));
    }

    /** The big cube takes the place of the small cube {@code replace} (or null: card to the Hand), and the other small cubes off a Claim are discarded. */
    private static void finishLoss(GameState g, Player p, String replace) {
        CardInst card = p.heldFreighter;
        p.heldFreighter = null;
        String node = null;
        if (replace != null) {
            if (isClaimKey(replace)) {
                node = siteOf(replace);
                g.sites.get(node).big = Boolean.TRUE;                      // the Factory stays: the Exploitation Track is unchanged
            } else {
                node = ((Mobile) p.stacks.get(replace)).node;
                p.stacks.set(replace, null);
            }
        }
        int dropped = p.stacks.mobile == null ? 0 : p.stacks.mobile.size();
        p.stacks.mobile = null;
        if (dropped > 0) Dice.log(g, p.name + " discards " + dropped + " small cube" + (dropped == 1 ? "" : "s") + " not on a Claim (1B7a).", p.idx, null);
        if (node != null && p.stacks.freighter != null) node = null; // a Freighter Stack exists already: the card goes to the Hand
        if (node != null) {
            Stack fs = Stack.at(node);
            fs.cards.add(card);
            p.stacks.freighter = fs;
            Dice.log(g, p.name + "'s big cube replaces a small cube at " + siteName(node) + ": the promoted Freighter stays in play as the new Freighter Stack (1B7a)" +
                    (g.sites.get(node) != null && g.sites.get(node).colony && Boolean.TRUE.equals(g.sites.get(node).big) ? "; on a Colony it may not lift off (G6b)." : "."), p.idx, "good");
        } else {
            p.hand.add(card.id);
            Dice.log(g, p.name + " leaves the big cube in their Reserves; the Freighter card returns to their Hand (1B7a).", p.idx, null);
        }
    }
}
