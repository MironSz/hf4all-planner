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
     * Is the Law of {@code ideology} in force now (O3b)? The Active Law sits there and there is no Anarchy (K2e: during Anarchy the Laws
     * are not active; they can still be lobbied, O4b). MODULE 0 HOOKS: UN General Assembly (every other Ideology with 2+ delegates) and
     * lobbying extend this later.
     */
    public static boolean lawActive(GameState g, String ideology) {
        return g.assembly != null && !g.anarchy && ideology.equals(g.assembly.law);
    }

    /** The Ideology ids whose Laws are in force now (just the Active Law until the UN General Assembly and lobbying exist). */
    public static List<String> activeLaws(GameState g) {
        List<String> out = new ArrayList<>();
        if (g.assembly != null && !g.anarchy) out.add(g.assembly.law);
        return out;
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
        List<String> top = leaders(g, withLegacy);
        String cur = g.assembly.law;
        int max = votes(g, top.get(0), withLegacy);
        if (max == 0) return;
        boolean curTop = top.contains(cur);
        if (top.size() == 1) {
            if (!curTop) moveLaw(g, top.get(0), chooser);
            return;
        }
        check(g.pending == null, "Another decision is pending: resolve it before the vote tally.");
        g.pending = Pending.politicsTally(chooser, top);
        Dice.log(g, g.players.get(chooser).name + " must move the Active Law: " + names(top) + " are tied for the most delegates"
                + (curTop ? " (it may stay)" : "") + " (vote tally).", chooser, null);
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
