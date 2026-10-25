package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.Rules;
import com.hf4all.game.model.Assembly;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Module 0 - Politics (O): the Political Assembly with its delegates, the Active Law (gold star) and the vote tally.
 *
 * <p>State: {@code GameState.assembly} ({@link Assembly}), null unless Module 0 is in play. Delegates are per-player counts in each of the
 * seven Ideologies. The primitives here ({@link #addDelegate}, {@link #removeDelegate}, {@link #moveDelegate}) change delegates only;
 * whoever performs an Operation / free action / event that changes them calls {@link #tally} afterwards (O3).
 */
public final class Politics {

    private Politics() {}

    /** The Ideology id of the centre of the assembly. */
    public static final String CENTRIST = "centrist";
    /** The most cubes a player owns, Factories and delegates together (I7f, O2a). */
    public static final int CUBES = 7;

    private static Rules rules() { return GameData.get().rules; }

    public static boolean active(GameState g) { return g.assembly != null; }

    /** The Ideology ids in placard order. */
    public static List<String> ids() {
        List<String> out = new ArrayList<>();
        for (Rules.Ideology i : rules().ideologies) out.add(i.id());
        return out;
    }

    public static boolean isIdeology(String id) { return rules().ideology(id) != null; }

    /** Are the two Ideologies adjacent (a delegate may move between them, O2b)? */
    public static boolean adjacent(String a, String b) {
        Rules.Ideology i = rules().ideology(a);
        return i != null && i.adj().contains(b);
    }

    /** The Ideology of a player colour ({@code Player.color}), the faction ideology (B6b); null for an unknown colour. */
    public static String ideologyOfColor(String color) {
        for (Rules.Ideology i : rules().ideologies) if (color != null && color.equals(i.color())) return i.id();
        return null;
    }

    /** Faction ideology (B6b): the Ideology of the player colour of the player's Crew. */
    public static String factionIdeology(Player p) { return ideologyOfColor(p.color); }

    /** The Ideology of a Colonist card from its cube string ("pale-green cube", "magenta cube"...) (2A6c); null when the card has none. */
    public static String colonistIdeology(String cube) {
        if (cube == null) return null;
        String c = cube.endsWith(" cube") ? cube.substring(0, cube.length() - 5) : cube;
        for (Rules.Ideology i : rules().ideologies) if (c.equals(i.cube())) return i.id();
        return null;
    }

    /** Set up the assembly (O1): the Active Law in centrist, one delegate of each player in their faction Ideology. */
    static void setup(GameState g) {
        Assembly a = new Assembly();
        for (String id : ids()) {
            a.delegates.put(id, new int[g.players.size()]);
            a.legacy.put(id, 0);
        }
        a.law = CENTRIST;
        g.assembly = a;
        for (Player p : g.players) addDelegate(g, p.idx, factionIdeology(p));
    }

    private static Assembly asm(GameState g) {
        check(g.assembly != null, "Module 0 (Politics) is not in play.");
        return g.assembly;
    }

    /** Delegates of one player in an Ideology. */
    public static int count(GameState g, String ideology, int pi) {
        int[] d = asm(g).delegates.get(ideology);
        check(d != null, "No such Ideology " + ideology + ".");
        return d[pi];
    }

    /** All delegates in an Ideology. */
    public static int count(GameState g, String ideology) {
        int n = 0;
        for (int x : asm(g).delegates.get(ideology)) n += x;
        return n;
    }

    /** All delegates of a player in the assembly. */
    public static int delegates(GameState g, int pi) {
        if (g.assembly == null) return 0;
        int n = 0;
        for (int[] d : g.assembly.delegates.values()) n += d[pi];
        return n;
    }

    /** The Ideologies where the player has a delegate. */
    public static List<String> withDelegate(GameState g, int pi) {
        List<String> out = new ArrayList<>();
        if (g.assembly == null) return out;
        for (var en : g.assembly.delegates.entrySet()) if (en.getValue()[pi] > 0) out.add(en.getKey());
        return out;
    }

    /**
     * Cubes the player has out of their 7 (I7f, O2a): Factory cubes (as {@code StateOps.smallCubesInUse}), delegates, and for the 1st Player
     * the Sunspot Cube. Module 0 only: in a core game the Sunspot Cube is not one of the seven, so this is just the Factory count there.
     */
    public static int cubesInUse(GameState g, int pi) {
        int n = StateOps.smallCubesInUse(g, pi);
        if (g.assembly == null) return n;
        return n + delegates(g, pi) + (pi == g.firstPlayer ? 1 : 0);
    }

    /** Cubes still in the player's Reserve. */
    public static int cubesFree(GameState g, int pi) { return CUBES - cubesInUse(g, pi); }

    /** Place a delegate (no tally, no cube limit: the caller checks I7f / discards first). */
    public static void addDelegate(GameState g, int pi, String ideology) {
        check(isIdeology(ideology), "No such Ideology.");
        asm(g).delegates.get(ideology)[pi]++;
    }

    /** Take a delegate off the assembly (no tally). */
    public static void removeDelegate(GameState g, int pi, String ideology) {
        check(isIdeology(ideology), "No such Ideology.");
        int[] d = asm(g).delegates.get(ideology);
        check(d[pi] > 0, "No delegate of yours in " + rules().ideology(ideology).name() + ".");
        d[pi]--;
    }

    /** Move a delegate to an adjacent Ideology (O2b; no tally). */
    public static void moveDelegate(GameState g, int pi, String from, String to) {
        check(isIdeology(from) && isIdeology(to), "No such Ideology.");
        check(adjacent(from, to), "A delegate moves to an adjacent Ideology only.");
        removeDelegate(g, pi, from);
        addDelegate(g, pi, to);
    }

    /** The Ideology holding the Active Law (null without Module 0). */
    public static String law(GameState g) { return g.assembly == null ? null : g.assembly.law; }

    /**
     * Is the Law of the Active Law's Ideology in force (O3b)? The star sits there and there is no Anarchy (K2e Lawlessness: the star still moves,
     * its Law is inactive). Per player and with the UN General Assembly and lobbying, use {@link #lawInForce}.
     */
    public static boolean lawActive(GameState g, String ideology) {
        return g.assembly != null && !g.anarchy && ideology.equals(g.assembly.law);
    }

    /**
     * How the Law of {@code ideology} is in force for player {@code pi} now, or null when it is not: "star" (the Active Law, not in Anarchy),
     * "unity" (the UN General Assembly is the Active Law and this other Ideology has 2+ delegates, O5c), "lobbied" (the player lobbied it this
     * Turn, only on their own Turn; works in Anarchy, O4).
     */
    public static String lawHow(GameState g, int pi, String ideology) {
        if (g.assembly == null) return null;
        if (lawActive(g, ideology)) return "star";
        if (lawActive(g, "unity") && !"unity".equals(ideology) && count(g, ideology) >= 2) return "unity";
        if (pi == g.current && ideology.equals(g.turn.lobbied)) return "lobbied";
        return null;
    }

    public static boolean lawInForce(GameState g, int pi, String ideology) { return lawHow(g, pi, ideology) != null; }

    /** The Ideology ids whose Laws are in force for the player, in placard order. */
    public static List<String> lawsInForce(GameState g, int pi) {
        List<String> out = new ArrayList<>();
        if (g.assembly != null) for (String id : ids()) if (lawInForce(g, pi, id)) out.add(id);
        return out;
    }

    /** The Ideology ids whose Laws are in force for the current player now. */
    public static List<String> activeLaws(GameState g) { return lawsInForce(g, g.current); }

    /** Freedom To Roam Treaty (O5f) in force for the player: an opponent's Factory or Bernal counts as their own for permissions. */
    public static boolean treaty(GameState g, int pi) { return lawInForce(g, pi, "individuality"); }

    /** Why the player cannot lobby now (O4), or null. A reason that depends on the Ideology is checked by {@link #lobbyBlock}. */
    public static String lobbyBlockAny(GameState g, int pi) {
        if (g.assembly == null) return "Module 0 (Politics) is not in play.";
        if (g.turn.lobbied != null) return "You already lobbied this Turn (once per Turn).";
        if (lawActive(g, "unity")) return "The UN General Assembly is the Active Law: no player may lobby any Law.";
        if (g.players.get(pi).aquas < 1) return "Lobbying costs 1 Aqua.";
        return null;
    }

    /** Why the player cannot lobby the Law of {@code ideology} now, or null. */
    public static String lobbyBlock(GameState g, int pi, String ideology) {
        String any = lobbyBlockAny(g, pi);
        if (any != null) return any;
        if (CENTRIST.equals(ideology)) return "Mishap Insurance can be lobbied only during a pad explosion.";
        if (count(g, ideology, pi) == 0) return "You have no delegate in " + rules().ideology(ideology).name() + ".";
        if (lawInForce(g, pi, ideology)) return "That Law is in force already.";
        return null;
    }

    /**
     * Lobby (O4), a free action once per Turn: pay 1 Aqua and discard one of your delegates in an Ideology whose Law is not in force for you; that
     * Law is in force for you for the rest of your Turn. A vote tally follows the discard.
     */
    public static void lobby(GameState g, String ideology) {
        Actions.requireFree(g);
        check(g.assembly != null, "Module 0 (Politics) is not in play.");
        check(isIdeology(ideology), "No such Ideology.");
        Player p = g.players.get(g.current);
        String why = lobbyBlock(g, p.idx, ideology);
        check(why == null, why);
        p.aquas -= 1;
        removeDelegate(g, p.idx, ideology);
        g.turn.lobbied = ideology;
        Rules.Ideology r = rules().ideology(ideology);
        Dice.log(g, p.name + " lobbies: pays 1 Aqua and discards a delegate in " + r.name() + "; " + r.lawName() + " is in force for them this Turn.", p.idx, null);
        tally(g);
    }

    /** The Ideologies with the most votes (placard order); legacy disks add to the count in the final vote only (O6a). */
    public static List<String> leaders(GameState g, boolean withLegacy) {
        List<String> top = new ArrayList<>();
        int max = -1;
        for (String id : ids()) {
            int n = votes(g, id, withLegacy);
            if (n > max) { max = n; top.clear(); }
            if (n == max) top.add(id);
        }
        return top;
    }

    /** Votes of an Ideology: its delegates, plus its legacy disks in the final vote. */
    public static int votes(GameState g, String ideology, boolean withLegacy) {
        return count(g, ideology) + (withLegacy ? asm(g).legacy.get(ideology) : 0);
    }

    /**
     * The vote tally (O3a), to run after any change of delegates by the active player: if an Ideology holds at least as many delegates as the
     * Active Law's, the active player must move the Active Law into an Ideology with the most delegates (staying is allowed when the current one is
     * among the most). One candidate: moved at once. Several: a {@code politicsTally} {@link Pending} the active player resolves with
     * {@link #resolveTally}. Nothing happens while no delegate is in the assembly. Must not be called while another decision is pending.
     */
    public static void tally(GameState g) { tally(g, g.current, false); }

    /** The tally for another chooser (the final 1st Player, O6a) and optionally counting legacy disks. */
    public static void tally(GameState g, int chooser, boolean withLegacy) {
        if (g.assembly == null) return;
        if (!tallyCore(g, chooser, withLegacy)) afterTally(g);
    }

    /** The tally itself; true when it left a {@code politicsTally} decision pending (the tally is then not complete yet). */
    private static boolean tallyCore(GameState g, int chooser, boolean withLegacy) {
        List<String> top = leaders(g, withLegacy);
        String cur = g.assembly.law;
        int max = votes(g, top.get(0), withLegacy);
        if (max == 0) return false;
        boolean curTop = top.contains(cur);
        if (top.size() == 1) {
            if (!curTop) moveLaw(g, top.get(0), chooser);
            return false;
        }
        check(g.pending == null, "Another decision is pending: resolve it before the vote tally.");
        g.pending = Pending.politicsTally(chooser, top);
        Dice.log(g, g.players.get(chooser).name + " must move the Active Law: " + names(top) + " are tied for the most delegates"
                + (curTop ? " (it may stay)" : "") + " (vote tally).", chooser, null);
        return true;
    }

    /** The player resolves a tied vote tally by naming the Ideology that gets the Active Law. */
    public static void resolveTally(GameState g, String ideology) {
        Pending pd = g.pending;
        check(pd != null && "politicsTally".equals(pd.type), "No vote tally choice pending.");
        check(ideology != null && pd.stacks.contains(ideology), "Choose one of the Ideologies tied for the most delegates.");
        int chooser = pd.queue.get(0);
        g.pending = null;
        if (ideology.equals(g.assembly.law)) {
            Dice.log(g, g.players.get(chooser).name + " keeps the Active Law in " + rules().ideology(ideology).name() + ".", chooser, null);
        } else moveLaw(g, ideology, chooser);
        afterTally(g);
    }

    /* ---------------------------------------------------------------------------------------------- queued decisions */

    /** Offer a decision: pending now, or queued behind the current pending (promoted by {@link #promote}). */
    private static void offer(GameState g, Pending pd) {
        if (g.pending == null) { g.pending = pd; return; }
        if (g.assembly.queue == null) g.assembly.queue = new ArrayList<>();
        g.assembly.queue.add(pd);
    }

    /** After every command: the next queued Module 0 decision becomes pending once nothing else is. */
    public static void promote(GameState g) {
        if (g.assembly == null || g.assembly.queue == null || g.pending != null) return;
        g.pending = g.assembly.queue.remove(0);
        if (g.assembly.queue.isEmpty()) g.assembly.queue = null;
    }

    /** A vote tally is complete (O3a): Martial Law of the Fundraise that caused it is offered now if it is in force (O5d). */
    private static void afterTally(GameState g) {
        Integer m = g.assembly.martial;
        if (m == null) return;
        g.assembly.martial = null;
        if (!lawInForce(g, m, "authority")) return;
        List<String> opts = new ArrayList<>();
        for (String id : ids()) for (Player q : g.players) if (q.idx != m && count(g, id, q.idx) > 0) opts.add(id + ":" + q.idx);
        if (opts.isEmpty()) return;
        Dice.log(g, g.players.get(m).name + " may discard an opponent delegate (Martial Law).", m, null);
        offer(g, Pending.politicsMartial(m, opts));
    }

    /** Martial Law: discard the opponent delegate named "ideology:player", or decline with null (O5d). */
    public static void resolveMartial(GameState g, String ref) {
        Pending pd = g.pending;
        check(pd != null && "politicsMartial".equals(pd.type), "No Martial Law choice pending.");
        int pi = pd.queue.get(0);
        if (ref == null || ref.isBlank()) {
            g.pending = null;
            Dice.log(g, g.players.get(pi).name + " does not use Martial Law.", pi, null);
            return;
        }
        check(pd.stacks.contains(ref), "Choose an opponent delegate.");
        String id = ref.substring(0, ref.indexOf(':'));
        int victim = Integer.parseInt(ref.substring(ref.indexOf(':') + 1));
        g.pending = null;
        removeDelegate(g, victim, id);
        Dice.log(g, g.players.get(pi).name + " discards a delegate of " + g.players.get(victim).name + " in " + rules().ideology(id).name() + " (Martial Law).", pi, null);
        tally(g, pi, false);
    }

    /* ---------------------------------------------------------------------------------------------- Fundraise (O2b) */

    /** The Aquas a Fundraise by this player gives now: 1, or the glory chits they hold anywhere while the Paleoconservative Directive is in force (O5b). */
    public static int fundraiseIncome(GameState g, int pi) {
        if (!lawInForce(g, pi, "honor")) return 1;
        Player p = g.players.get(pi);
        int n = p.glories.size();
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        if (loc != null && g.players.get(loc.pi()).stacks.get(loc.key()).cards.get(loc.idx()).glory != null) n++;
        return n;
    }

    /** The Ideologies a Fundraise may elect a delegate into: the faction Ideology and those with a delegate of the player (O2b). */
    public static List<String> electable(GameState g, int pi) {
        List<String> out = new ArrayList<>();
        String own = factionIdeology(g.players.get(pi));
        for (String id : ids()) if (id.equals(own) || count(g, id, pi) > 0) out.add(id);
        return out;
    }

    /**
     * Fundraise (O2b), the Operation that replaces Income in Module 0: receive the income, optionally elect a delegate from the Reserve into
     * {@code elect}, optionally move one delegate from {@code moveFrom} to the adjacent {@code moveTo} (it may be the one just elected); then one vote
     * tally, then Martial Law if in force. Nulls skip the optional steps.
     */
    public static void fundraise(GameState g, String elect, String moveFrom, String moveTo) {
        Operations.requireOp(g);
        check(g.assembly != null, "Fundraise belongs to Module 0 (Politics); there Income is replaced by it.");
        Player p = g.players.get(g.current);
        if (elect != null && elect.isBlank()) elect = null;
        if (moveFrom != null && moveFrom.isBlank()) moveFrom = null;
        if (elect != null) {
            check(electable(g, p.idx).contains(elect), "A delegate is elected into your faction Ideology or one where you already have a delegate.");
            check(cubesFree(g, p.idx) > 0, "All 7 of your cubes are in use: discard a Factory cube or a delegate first.");
        }
        if (moveFrom != null) {
            check(moveTo != null && isIdeology(moveFrom) && isIdeology(moveTo), "Choose where the delegate moves.");
            check(adjacent(moveFrom, moveTo), "A delegate moves to an adjacent Ideology only.");
            check(count(g, moveFrom, p.idx) + (moveFrom.equals(elect) ? 1 : 0) > 0, "You have no delegate in " + rules().ideology(moveFrom).name() + ".");
        }
        int income = fundraiseIncome(g, p.idx);
        boolean directive = lawInForce(g, p.idx, "honor");
        Operations.done(g, "fundraise");
        p.aquas += income;
        Dice.log(g, p.name + " fundraises: +" + income + " Aqua" + (income == 1 ? "" : "s") + (directive ? " (Paleoconservative Directive: one per glory chit)" : "") + ".");
        if (elect != null) {
            addDelegate(g, p.idx, elect);
            Dice.log(g, p.name + " elects a delegate into " + rules().ideology(elect).name() + ".", p.idx, null);
        }
        if (moveFrom != null) {
            moveDelegate(g, p.idx, moveFrom, moveTo);
            Dice.log(g, p.name + " moves a delegate from " + rules().ideology(moveFrom).name() + " to " + rules().ideology(moveTo).name() + ".", p.idx, null);
        }
        g.assembly.martial = p.idx;
        tally(g);
    }

    /* ---------------------------------------------------------------------------------------------- cubes and Representation */

    /** Discard one of your own delegates (a free action); a vote tally follows. */
    public static void discardDelegate(GameState g, String ideology) {
        Actions.requireFree(g);
        check(g.assembly != null, "Module 0 (Politics) is not in play.");
        Player p = g.players.get(g.current);
        removeDelegate(g, p.idx, ideology);
        Dice.log(g, p.name + " discards a delegate in " + rules().ideology(ideology).name() + ".", p.idx, null);
        tally(g);
    }

    /** Representation (O2c): after a Colony is built or a Human exomigrates, the player may place a cube as a delegate into {@code ideology} (null: nothing). */
    public static void offerRepresentation(GameState g, Player p, String ideology) {
        if (g.assembly == null || ideology == null) return;
        offer(g, Pending.politicsRepresent(p.idx, ideology));
    }

    /**
     * Resolve Representation: {@code place} puts a cube into the Ideology (then a vote tally), else declines. Without a free cube a
     * {@code discard} of one's own cube comes first: "delegate:IDEOLOGY" or "factory:SITE".
     */
    public static void resolveRepresentation(GameState g, boolean place, String discard) {
        Pending pd = g.pending;
        check(pd != null && "politicsRepresent".equals(pd.type), "No Representation choice pending.");
        int pi = pd.queue.get(0);
        Player p = g.players.get(pi);
        String id = pd.stacks.get(0);
        if (!place) {
            g.pending = null;
            Dice.log(g, p.name + " places no delegate into " + rules().ideology(id).name() + ".", pi, null);
            return;
        }
        if (cubesFree(g, pi) <= 0) {
            check(discard != null && !discard.isBlank(), "All 7 of your cubes are in use: discard a Factory cube or a delegate to make room, or decline.");
            if (discard.startsWith("delegate:")) removeDelegate(g, pi, discard.substring(9));
            else if (discard.startsWith("factory:")) Actions.discardFactoryCube(g, p, discard.substring(8));
            else check(false, "Discard a delegate or a Factory cube.");
            Dice.log(g, p.name + " discards a cube to make room.", pi, null);
        }
        g.pending = null;
        addDelegate(g, pi, id);
        Dice.log(g, p.name + " places a delegate into " + rules().ideology(id).name() + " (Representation).", pi, null);
        tally(g, pi, false);
    }

    private static void moveLaw(GameState g, String ideology, int pi) {
        Rules.Ideology i = rules().ideology(ideology);
        g.assembly.law = ideology;
        Dice.log(g, g.players.get(pi).name + " moves the Active Law (gold star) into " + i.name() + ": " + i.lawName() + " is active.", pi, null);
    }

    private static String names(List<String> ids) {
        List<String> n = new ArrayList<>();
        for (String id : ids) n.add(rules().ideology(id).name());
        return String.join(", ", n);
    }
}
