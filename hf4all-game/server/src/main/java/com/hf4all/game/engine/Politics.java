package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.Rules;
import com.hf4all.game.model.Assembly;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        if (g.players.size() == 1 && StateOps.hasModule(g, "m4")) { // 4G3a: the solitaire political assembly - one more delegate in centrist
            a.solitaire = true;
            addDelegate(g, 0, CENTRIST);
            Dice.log(g, "Solitaire political assembly (4G3): an additional delegate goes into centrist; the Laws are the solitaire ones.", null, "system");
        }
    }

    /** The solitaire political assembly (4G3) is in use: one player with Modules 0 and 4. */
    public static boolean solo(GameState g) { return g.assembly != null && Boolean.TRUE.equals(g.assembly.solitaire); }

    /** Lobbying costs 1 Aqua, or nothing under the solitaire Unity Law "Sol Unification" (4G3f). */
    public static int lobbyCost(GameState g) { return solo(g) && lawActive(g, "unity") ? 0 : 1; }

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

    /** All delegates of a player: in the assembly, and (Module 4) the partner delegates on enterprises, which count as delegates (4B8b). */
    public static int delegates(GameState g, int pi) {
        if (g.assembly == null) return 0;
        int n = Contracts.partnerDelegates(g, pi);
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
    public static int cubesFree(GameState g, int pi) { return cubeLimit(g, pi) - cubesInUse(g, pi); }

    /** TW Evaluation Committee (4B2f): the player may use Claim disks as delegates, so the cubes they may have out grow by the Claim disks they have left. */
    public static int cubeLimit(GameState g, int pi) {
        if (g.contracts == null || Contracts.has(g, g.players.get(pi), "claimDelegates") == 0) return CUBES;
        return CUBES + Math.max(0, 9 - StateOps.counts(g, pi).claims());
    }

    /** Delegates (and other cubes) placed on Claim disks beyond the 7 cubes. */
    public static int diskDelegates(GameState g, int pi) {
        if (g.contracts == null || g.assembly == null || Contracts.has(g, g.players.get(pi), "claimDelegates") == 0) return 0;
        return Math.max(0, cubesInUse(g, pi) - CUBES);
    }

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
        return g.assembly != null && !g.anarchy && g.war == null && ideology.equals(g.assembly.law);
    }

    /**
     * How the Law of {@code ideology} is in force for player {@code pi} now, or null when it is not: "star" (the Active Law, not in Anarchy),
     * "unity" (the UN General Assembly is the Active Law and this other Ideology has 2+ delegates, O5c), "lobbied" (the player lobbied it this
     * Turn, only on their own Turn; works in Anarchy, O4).
     */
    public static String lawHow(GameState g, int pi, String ideology) {
        if (g.assembly == null) return null;
        if (lawActive(g, ideology)) return "star";
        if (!solo(g) && lawActive(g, "unity") && !"unity".equals(ideology) && count(g, ideology) >= 2) return "unity";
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

    /** Freedom To Roam at the Spaces: the Law in force, or a promoted Singularity (M4) of the player Colocated with one of them (any player's Site / Bernal). */
    public static boolean treatyAt(GameState g, int pi, String... nodes) {
        if (treaty(g, pi)) return true;
        Player p = g.players.get(pi);
        for (String n : nodes) if (n != null && Colonists.treatyHere(g, p, n)) return true;
        return false;
    }

    /** Why the player cannot lobby now (O4), or null. A reason that depends on the Ideology is checked by {@link #lobbyBlock}. */
    public static String lobbyBlockAny(GameState g, int pi) {
        if (g.assembly == null) return "Module 0 (Politics) is not in play.";
        if (g.turn.lobbied != null) return "You already lobbied this Turn (once per Turn).";
        if (War.independent(g, pi)) return "During the War of Independence only Loyalists may lobby.";
        if (!solo(g) && lawActive(g, "unity")) return "The UN General Assembly is the Active Law: no player may lobby any Law.";
        if (g.war == null && lobbyCost(g) > 0 && g.players.get(pi).aquas < lobbyCost(g)) return "Lobbying costs 1 Aqua.";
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
        int cost = lobbyCost(g);
        if (g.war == null) p.aquas -= cost; // the payment is waived during War
        if (solo(g) && "authority".equals(ideology)) g.assembly.lobbiedAuthority = true; // 4G3e: the same delegate may serve Regime Change
        boolean keep = Futures.has(g, p, "freeLobby"); // Supreme Cult Future: the delegate used is not removed
        if (!keep) removeDelegate(g, p.idx, ideology);
        g.turn.lobbied = ideology;
        Rules.Ideology r = rules().ideology(ideology);
        Dice.log(g, p.name + " lobbies: " + (g.war == null ? (cost == 0 ? "pays nothing (Sol Unification)" : "pays 1 Aqua") : "no payment during War") + (keep ? " (the delegate in " + r.name() + " stays - Supreme Cult)" : " and discards a delegate in " + r.name()) + "; " + r.lawName() + " is in force for them this Turn.", p.idx, null);
        if (!keep) tally(g);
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
        int n = 0;
        int[] d = asm(g).delegates.get(ideology);
        for (int pi = 0; pi < d.length; pi++) n += d[pi] * (Futures.has(g, g.players.get(pi), "delegatesDouble") ? 2 : 1); // TW Commander (M4): your delegates count as 2 votes
        return n + (withLegacy ? asm(g).legacy.get(ideology) : 0);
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
        if (g.pending != null) { // another decision is open (an event's choice, Representation...): the tally waits in the queue and runs afresh later
            if (g.assembly.queue == null) g.assembly.queue = new ArrayList<>();
            g.assembly.queue.add(Pending.politicsRetally(chooser, withLegacy));
            return true;
        }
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
        while (g.assembly != null && g.assembly.queue != null && g.pending == null) {
            Pending head = g.assembly.queue.remove(0);
            if (g.assembly.queue.isEmpty()) g.assembly.queue = null;
            if ("politicsRetally".equals(head.type)) tally(g, head.queue.get(0), head.cards != null); // a tally that had to wait: run it on the delegates as they are now
            else if ("contractLateMarker".equals(head.type)) Contracts.evaluateLate(g, head.queue.get(0)); // Module 4: the late fee decision of a Turn start that had to wait
            else g.pending = head;
        }
    }

    /**
     * Set a decision that must be answered before any queued Module 0 decision (an event's choice, K2b/K2c/K2d): a Module 0 decision that is
     * pending already goes back to the front of the queue, so nothing is overwritten.
     */
    public static void setPendingFirst(GameState g, Pending pd) {
        if (g.assembly != null && g.pending != null && (g.pending.type.startsWith("politics") || g.pending.type.equals("contractLate") || g.pending.type.equals("contractInsure") || g.pending.type.startsWith("colonist"))) {
            if (g.assembly.queue == null) g.assembly.queue = new ArrayList<>();
            g.assembly.queue.add(0, g.pending);
        }
        g.pending = pd;
    }

    /** Module 4: the late fee decision of player {@code pi} (start of their Turn) waits in the queue behind the decisions that are open. */
    static void queueMarker(GameState g, int pi) {
        Pending m = new Pending();
        m.type = "contractLateMarker";
        m.queue = new ArrayList<>(List.of(pi));
        if (g.assembly.queue == null) g.assembly.queue = new ArrayList<>();
        g.assembly.queue.add(m);
    }

    /** A vote tally is complete (O3a): Martial Law of the Fundraise that caused it is offered now if it is in force (O5d). */
    private static void afterTally(GameState g) {
        String ye = g.assembly.yearEnd;
        if ("final".equals(ye)) { g.assembly.yearEnd = null; Events.finish(g); return; } // the final vote is complete: the game ends (O6a)
        if ("year".equals(ye)) { resumeYear(g); return; }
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
        if (!solo(g) && loc != null && g.players.get(loc.pi()).stacks.get(loc.key()).cards.get(loc.idx()).glory != null) n++; // Paleoconservative Directive II (4G3g): only chits brought back to LEO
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
    public static void fundraise(GameState g, String elect, String moveFrom, String moveTo) { fundraise(g, elect, moveFrom, moveTo, null, false, null, null); }

    public static void fundraise(GameState g, String elect, String moveFrom, String moveTo, String partner, boolean permission, String moveFrom2, String moveTo2) {
        fundraise(g, elect, moveFrom, moveTo, partner, permission, moveFrom2, moveTo2, null, null);
    }

    /**
     * Fundraise with the Module 4 additions: {@code partner} ("owner:index" of an opponent's enterprise) puts the delegate onto that enterprise instead of into
     * the assembly (4B8a), with the owner's negotiated permission ({@code permission} - the mover claims it, as for the other permissions, 4B8b); The Presence
     * (a promoted Colonist) and the heart augmentation's delegate-move side (4C3) each allow one more move ({@code moveFrom2} / {@code moveTo2}, then {@code moveFrom3} / {@code moveTo3}).
     */
    public static void fundraise(GameState g, String elect, String moveFrom, String moveTo, String partner, boolean permission, String moveFrom2, String moveTo2, String moveFrom3, String moveTo3) {
        Operations.requireOp(g);
        War.requireNoEarth(g, "Fundraise");
        check(g.assembly != null, "Fundraise belongs to Module 0 (Politics); there Income is replaced by it.");
        Player p = g.players.get(g.current);
        if (elect != null && elect.isBlank()) elect = null;
        if (partner != null && partner.isBlank()) partner = null;
        if (partner != null) {
            check(elect == null, "A Fundraise places its delegate either in the assembly or on an enterprise (4B8a).");
            check(cubesFree(g, p.idx) > 0, "All 7 of your cubes are in use: discard a Factory cube or a delegate first.");
            Contracts.checkPartner(g, p, partner, permission);
        }
        if (elect != null) {
            check(electable(g, p.idx).contains(elect), "A delegate is elected into your faction Ideology or one where you already have a delegate.");
            check(cubesFree(g, p.idx) > 0, "All 7 of your cubes are in use: discard a Factory cube or a delegate first.");
        }
        List<String[]> moves = new ArrayList<>();
        String[][] asked = {{moveFrom, moveTo}, {moveFrom2, moveTo2}, {moveFrom3, moveTo3}};
        for (String[] m : asked) {
            if (m[0] == null || m[0].isBlank()) continue;
            check(m[1] != null && isIdeology(m[0]) && isIdeology(m[1]), "Choose where the delegate moves.");
            check(adjacent(m[0], m[1]), "A delegate moves to an adjacent Ideology only.");
            moves.add(m);
        }
        int allowed = 1 + (Colonists.has(g, p, "fundraiseMove2") ? 1 : 0) + Augmentations.extraMoves(g, p);
        check(moves.size() <= allowed, allowed == 1 ? "A Fundraise moves one delegate; The Presence or a heart augmentation (delegate-move side) allows one more each."
                : "This Fundraise allows " + allowed + " delegate moves.");
        Map<String, Integer> have = new LinkedHashMap<>();
        for (String id : ids()) have.put(id, count(g, id, p.idx));
        if (elect != null) have.merge(elect, 1, Integer::sum);
        for (String[] m : moves) {
            check(have.get(m[0]) > 0, "You have no delegate in " + rules().ideology(m[0]).name() + " to move.");
            have.merge(m[0], -1, Integer::sum);
            have.merge(m[1], 1, Integer::sum);
        }
        int income = fundraiseIncome(g, p.idx) + Contracts.has(g, p, "fundraiseAqua"); // Rivalry: 1 additional Aqua when fundraising
        boolean directive = lawInForce(g, p.idx, "honor");
        Operations.done(g, "fundraise");
        p.aquas += income;
        GameEvents.emit(g, "Fundraise", p.idx).put("income", income).put("elect", elect).put("partner", partner);
        Dice.log(g, p.name + " fundraises: +" + income + " Aqua" + (income == 1 ? "" : "s") + (directive ? " (Paleoconservative Directive: one per glory chit)" : "") + ".");
        if (elect != null) {
            addDelegate(g, p.idx, elect);
            Dice.log(g, p.name + " elects a delegate into " + rules().ideology(elect).name() + ".", p.idx, null);
        }
        for (int i = 0; i < moves.size(); i++) {
            String[] m = moves.get(i);
            moveDelegate(g, p.idx, m[0], m[1]);
            Dice.log(g, p.name + " moves " + (i == 0 ? "a" : "another") + " delegate from " + rules().ideology(m[0]).name() + " to " + rules().ideology(m[1]).name() + (i > 0 ? " (extra move)" : "") + ".", p.idx, null);
        }
        if (partner != null) Contracts.placePartner(g, p, partner);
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
            else if (discard.startsWith("partner:")) Contracts.removePartner(g, pi, discard.substring(8));
            else if (discard.startsWith("factory:")) Actions.discardFactoryCube(g, p, discard.substring(8));
            else check(false, "Discard a delegate or a Factory cube.");
            Dice.log(g, p.name + " discards a cube to make room.", pi, null);
        }
        g.pending = null;
        addDelegate(g, pi, id);
        Dice.log(g, p.name + " places a delegate into " + rules().ideology(id).name() + " (Representation).", pi, null);
        tally(g, pi, false);
    }

    /** Take a partner delegate of the current player off an enterprise (a free action; enterprise cubes are removed like any cube, I7f, 4B8). */
    public static void discardPartner(GameState g, String ref) {
        Actions.requireFree(g);
        Player p = g.players.get(g.current);
        Contracts.removePartner(g, p.idx, ref);
        Dice.log(g, p.name + " takes a partner delegate off an enterprise.", p.idx, null);
    }

    private static void moveLaw(GameState g, String ideology, int pi) {
        Rules.Ideology i = rules().ideology(ideology);
        g.assembly.law = ideology;
        Dice.log(g, g.players.get(pi).name + " moves the Active Law (gold star) into " + i.name() + ": " + i.lawName() + " is active.", pi, null);
    }

    /* ---------------------------------------------------------------------------------------------- Anarchy Purge Roll (K2e) */

    /**
     * The Purge Roll of the Anarchy event: roll 1d6, discard one delegate of every player in the Ideology with that number (centrist has none),
     * then a vote tally. An event is not a player's own decision, so the 1st Player is the one who chooses a tied tally. Returns the text for the event display.
     */
    public static String purge(GameState g) {
        int die = Dice.d6(g, "Purge Roll (Anarchy)", null);
        Rules.Ideology target = null;
        for (Rules.Ideology i : rules().ideologies) if (i.die() != null && i.die() == die) target = i;
        List<String> lost = new ArrayList<>();
        for (Player p : g.players) {
            if (count(g, target.id(), p.idx) > 0) {
                removeDelegate(g, p.idx, target.id());
                lost.add(p.name);
            }
        }
        String text = "Purge Roll " + die + ": " + target.name() + (lost.isEmpty() ? " has no delegates." : " - a delegate of " + String.join(", ", lost) + " is discarded.");
        Dice.log(g, "Purge: " + text, null, "event");
        tally(g, g.firstPlayer, false);
        return text;
    }

    /* ---------------------------------------------------------------------------------------------- Mishap Insurance (O5g) */

    /** The pad explosion takes the card {@code ref} ("stack:index") of player {@code pi}: noted, not yet decommissioned (Module 0 games). */
    public static void planPadLoss(GameState g, int pi, String ref) {
        Player p = g.players.get(pi);
        String key = ref.substring(0, ref.indexOf(':'));
        var c = p.stacks.get(key).cards.get(Integer.parseInt(ref.substring(ref.indexOf(':') + 1)));
        if (g.assembly.pad == null) g.assembly.pad = new ArrayList<>();
        g.assembly.pad.add(new Assembly.PadLoss(pi, ref, Cards.stats(c).name, Cards.massOf(c)));
    }

    private static Assembly.PadLoss padLoss(GameState g, int pi) {
        if (g.assembly.pad != null) for (Assembly.PadLoss l : g.assembly.pad) if (l.pi == pi) return l;
        return null;
    }

    /** Is the player insured now: Mishap Insurance in force for them with a delegate in centrist, or lobbied for this event (O5g)? */
    private static boolean insured(GameState g, Assembly.PadLoss l) {
        return Boolean.TRUE.equals(l.insured) || (count(g, CENTRIST, l.pi) > 0 && lawInForce(g, l.pi, CENTRIST));
    }

    /**
     * All choices of the pad explosion are made (K2c): before the cards are decommissioned every player who loses one, has a delegate in centrist,
     * is not insured already and can pay may lobby Mishap Insurance - out of their Turn, in player order from the 1st Player, each deciding with the lost card
     * known (O5g, O4a). Nobody eligible (or the UN General Assembly, which bans lobbying): the event is finished at once.
     */
    public static void padInsurance(GameState g) {
        if (g.assembly == null || g.assembly.pad == null) return;
        List<Integer> eligible = new ArrayList<>();
        if (!lawActive(g, "unity")) {
            for (int pi : StateOps.order(g)) {
                Assembly.PadLoss l = padLoss(g, pi);
                if (l != null && count(g, CENTRIST, pi) > 0 && !insured(g, l) && !War.independent(g, pi) && (g.war != null || g.players.get(pi).aquas >= 1)) eligible.add(pi);
            }
        }
        if (eligible.isEmpty()) { padFinish(g); return; }
        Dice.log(g, "Mishap Insurance may be lobbied before the cards are lost (pay 1 Aqua and discard a delegate in centrist): " + names(eligible, g) + " decide.", null, "event");
        setPendingFirst(g, Pending.politicsInsure(eligible)); // the event's decision comes before any queued Representation / Martial Law
    }

    private static String names(List<Integer> pis, GameState g) {
        List<String> n = new ArrayList<>();
        for (int pi : pis) n.add(g.players.get(pi).name);
        return String.join(", ", n);
    }

    /** The player at the head of the insurance queue lobbies Mishap Insurance (1 Aqua, a centrist delegate) or declines. */
    public static void resolveInsurance(GameState g, boolean accept) {
        Pending pd = g.pending;
        check(pd != null && "politicsInsure".equals(pd.type), "No insurance choice pending.");
        int pi = pd.queue.get(0);
        Player p = g.players.get(pi);
        Assembly.PadLoss l = padLoss(g, pi);
        if (accept) {
            check(g.war != null || p.aquas >= 1, "Lobbying costs 1 Aqua.");
            check(count(g, CENTRIST, pi) > 0, "You have no delegate in centrist.");
            if (g.war == null) p.aquas -= 1;
            removeDelegate(g, pi, CENTRIST);
            l.insured = true;
            g.assembly.retally = true;
            Dice.log(g, p.name + " lobbies Mishap Insurance: pays 1 Aqua and discards a delegate in centrist; " + l.card + " is insured.", pi, null);
        } else Dice.log(g, p.name + " does not lobby Mishap Insurance.", pi, null);
        pd.queue.remove(0);
        if (pd.queue.isEmpty()) { g.pending = null; padFinish(g); }
    }

    /** The pad explosion takes its cards, the insured players receive the Mass of theirs in Aquas, and a tally follows a lobbied delegate. */
    private static void padFinish(GameState g) {
        List<Assembly.PadLoss> losses = g.assembly.pad;
        g.assembly.pad = null;
        boolean retally = Boolean.TRUE.equals(g.assembly.retally);
        g.assembly.retally = null;
        if (losses == null) return;
        for (Assembly.PadLoss l : losses) {
            boolean ins = Boolean.TRUE.equals(l.insured) || (count(g, CENTRIST, l.pi) > 0 && lawInForce(g, l.pi, CENTRIST));
            String name = Events.padDecommission(g, l.pi, l.ref);
            Player p = g.players.get(l.pi);
            Dice.log(g, p.name + " loses " + name + " to the pad explosion (K2c).", p.idx, null);
            if (ins) {
                p.aquas += l.mass;
                Dice.log(g, p.name + " is paid " + l.mass + " Aqua" + (l.mass == 1 ? "" : "s") + " by Mishap Insurance for " + name + ".", p.idx, "good");
            }
        }
        if (retally) tally(g, g.firstPlayer, false);
    }

    /* ---------------------------------------------------------------------------------------------- 12-year legacy, final vote, baton pass (O6) */

    /** The Ideologies with a circular legacy spot (centrist has none). */
    public static List<String> legacyIdeologies() {
        List<String> out = new ArrayList<>();
        for (String id : ids()) if (!CENTRIST.equals(id)) out.add(id);
        return out;
    }

    /** A Seniority Disk was just removed (D2, O6): the 1st Player places it into an Ideology's legacy spot. */
    public static void seniorityThreshold(GameState g) {
        g.pending = Pending.politicsLegacy(g.firstPlayer, legacyIdeologies());
        if (Futures.anyHas(g, "legacyToAuthority")) { // Supreme Cult Future: every Seniority Disk migrates to authority - no choice
            Dice.log(g, "The Seniority Disk migrates to authority (Supreme Cult).", null, "system");
            resolveLegacy(g, "authority");
            return;
        }
        Dice.log(g, g.players.get(g.firstPlayer).name + " places the Seniority Disk into an Ideology (12-Year Legacy).", g.firstPlayer, null);
    }

    /**
     * The 1st Player places the disk. The final one (none left) ends the game after the final vote: a tally counting delegates and legacy disks, a tie
     * chosen by the 1st Player; the game ends once that tally is complete (the Active Law in {@code assembly.law}, Anarchy as it is, count for the scoring).
     * Otherwise the Term Limits Baton Pass follows.
     */
    public static void resolveLegacy(GameState g, String ideology) {
        Pending pd = g.pending;
        check(pd != null && "politicsLegacy".equals(pd.type), "No legacy placement pending.");
        check(ideology != null && pd.stacks.contains(ideology), "Choose an Ideology with a circular legacy spot.");
        int fp = pd.queue.get(0);
        g.pending = null;
        g.assembly.legacy.merge(ideology, 1, Integer::sum);
        Dice.log(g, g.players.get(fp).name + " places the Seniority Disk into " + rules().ideology(ideology).name() + " (legacy: a vote in the final vote only).", fp, null);
        if (g.seniority <= 0) {
            Dice.log(g, "Final vote: delegates and legacy disks are counted.", null, "system");
            g.assembly.yearEnd = "final";
            tally(g, fp, true);
            return;
        }
        baton(g);
    }

    /** Martial Law in force at the year end (O5d, O6b): the star's Law or the UN extra one; a lobbied Law is a Turn effect and does not count here. */
    public static boolean martialInForce(GameState g) {
        return lawActive(g, "authority") || (lawActive(g, "unity") && count(g, "authority") >= 2);
    }

    /** Who holds the Sunspot Cube: the 1st Player, or under a Climate Control Bernal (2B4c) the player it supersedes ({@code firstBase}). */
    public static int cubeHolder(GameState g) { return g.firstBase != null ? g.firstBase : g.firstPlayer; }

    /** Cubes the players could discard to make room: "delegate:IDEOLOGY" and "factory:SITE" of player {@code pi} (never a colonized, Dirtside or big-cube Factory). */
    public static List<String> discardableCubes(GameState g, int pi) {
        List<String> out = new ArrayList<>();
        for (String id : ids()) if (count(g, id, pi) > 0) out.add("delegate:" + id);
        out.addAll(Contracts.partnerRefs(g, pi));
        var dirt = BernalStack.dirtsides(g);
        for (String site : StateOps.siteIds(g)) {
            var s = g.sites.get(site);
            if (s.factory && s.claim != null && s.claim == pi && !s.colony && !Boolean.TRUE.equals(s.big) && dirt.stream().noneMatch(d -> d.site().equals(site))) out.add("factory:" + site);
        }
        return out;
    }

    /** Why player {@code pi} cannot be named the next 1st Player, or null (O6b: Cube Swap needs a cube they could discard). */
    public static String batonBlock(GameState g, int pi) {
        if (pi == cubeHolder(g)) return "They hold the Sunspot Cube: the Baton passes to another player.";
        if (g.firstBase == null && cubesInUse(g, pi) >= CUBES && discardableCubes(g, pi).isEmpty()) return "No free cube and none they could discard (Cube Swap).";
        return null;
    }

    /** The Term Limits Baton Pass (O6b), unless Martial Law is in force; then the year goes on. */
    private static void baton(GameState g) {
        if (martialInForce(g)) {
            Dice.log(g, "Martial Law prevents the change of 1st Player.", null, "system");
            resumeYear(g);
            return;
        }
        List<String> ok = new ArrayList<>();
        for (Player p : g.players) if (batonBlock(g, p.idx) == null) ok.add(String.valueOf(p.idx));
        if (ok.isEmpty()) { // nobody can take it (for instance 1 player): the Sunspot Cube stays
            Dice.log(g, "Nobody can become 1st Player: the Sunspot Cube stays.", null, "system");
            resumeYear(g);
            return;
        }
        g.pending = Pending.politicsBaton(g.firstPlayer, ok);
    }

    /** The 1st Player names the next 1st Player (the Sunspot Cube moves; with a Climate Control Bernal only the base holder changes). */
    public static void resolveBaton(GameState g, int pi) {
        Pending pd = g.pending;
        check(pd != null && "politicsBaton".equals(pd.type), "No Baton Pass pending.");
        check(pd.stacks.contains(String.valueOf(pi)), "Choose another player who can take the Sunspot Cube.");
        Player np = g.players.get(pi);
        g.pending = null;
        Dice.log(g, g.players.get(pd.queue.get(0)).name + " passes the Baton: " + np.name + " becomes 1st Player" + (g.firstBase != null ? " (the Climate Control Bernal keeps its owner first in practice)" : "") + ".", pi, "system");
        if (g.firstBase != null) { g.firstBase = pi; resumeYear(g); return; }
        g.firstPlayer = pi;
        if (cubesInUse(g, pi) <= CUBES) { resumeYear(g); return; }   // the Sunspot Cube fits among their 7 cubes
        List<String> opts = discardableCubes(g, pi);                 // Cube Swap: a valid cube goes at once
        if (opts.size() == 1) { cubeSwap(g, pi, opts.get(0)); return; } // a single choice is applied by itself
        g.pending = Pending.politicsCubeSwap(pi, opts);
        Dice.log(g, np.name + " has no free cube for the Sunspot Cube and must discard one (Cube Swap).", pi, null);
    }

    public static void resolveCubeSwap(GameState g, String ref) {
        Pending pd = g.pending;
        check(pd != null && "politicsCubeSwap".equals(pd.type), "No Cube Swap pending.");
        check(ref != null && pd.stacks.contains(ref), "Choose a cube to discard.");
        int pi = pd.queue.get(0);
        g.pending = null;
        cubeSwap(g, pi, ref);
    }

    private static void cubeSwap(GameState g, int pi, String ref) {
        Player p = g.players.get(pi);
        if (ref.startsWith("partner:")) {
            Contracts.removePartner(g, pi, ref.substring(8));
            Dice.log(g, p.name + " takes a partner delegate off an enterprise (Cube Swap).", pi, null);
            resumeYear(g);
            return;
        }
        if (ref.startsWith("delegate:")) {
            removeDelegate(g, pi, ref.substring(9));
            Dice.log(g, p.name + " discards a delegate in " + rules().ideology(ref.substring(9)).name() + " (Cube Swap).", pi, null);
            g.assembly.yearEnd = "year";
            tally(g, pi, false);   // the removed delegate is tallied; the year continues when it is complete
            return;
        }
        Actions.discardFactoryCube(g, p, ref.substring(8));
        resumeYear(g);
    }

    private static void resumeYear(GameState g) {
        g.assembly.yearEnd = null;
        Events.continueYear(g);
    }

    /* ---------------------------------------------------------------------------------------------- scoring (M2a, M2c, O7) */

    /** Glory chits the player holds anywhere: scored ones and the one a Crew still carries (O5b, O7b). */
    public static int gloryChits(GameState g, int pi) {
        Player p = g.players.get(pi);
        int n = p.glories.size();
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        if (loc != null && g.players.get(loc.pi()).stacks.get(loc.key()).cards.get(loc.idx()).glory != null) n++;
        return n;
    }

    /** Is the Site one with a hazardous lander burn (O7f): a lander burn Space next to it, along a route, that carries a hazard? */
    public static boolean hazardLanderSite(String site) {
        var map = GameData.get().map;
        for (var r : map.routes(site)) {
            String other = site.equals(r.from) ? r.to : r.from;
            var n = map.node(other);
            if (n != null && n.land > 0 && n.haz != null) return true;
        }
        return false;
    }

    /**
     * Tokens (wood / plastic pieces) of the player on Sites with hazardous lander burns (O7f): Claim disk, Factory cube, Colony dome, and their Rocket,
     * Freighter big cube, Mobile Factories off a Claim and Bernal Figures standing on such a Site. Outposts are cardboard and score nothing (M2a).
     */
    public static int hazardLanderTokens(GameState g, int pi) {
        Player p = g.players.get(pi);
        int n = 0;
        for (String id : StateOps.siteIds(g)) {
            var s = g.sites.get(id);
            if (s.claim == null || s.claim != pi || !hazardLanderSite(id)) continue;
            n += 1 + (s.factory ? 1 : 0) + (s.colony ? 1 : 0);
        }
        for (String k : List.of("rocket", FreighterStack.KEY, BernalStack.KALPANA, BernalStack.STANFORD)) {
            var st = p.stacks.get(k);
            if (st != null && GameData.get().map.isSite(st.node) && hazardLanderSite(st.node)) n++;
        }
        if (p.stacks.mobile != null) for (var m : p.stacks.mobile) if (GameData.get().map.isSite(m.node) && hazardLanderSite(m.node)) n++;
        return n;
    }

    /**
     * Politics VP of the player by the Active Law (O7, M2c); 0 in Anarchy. {@code factoryCubes} / {@code claims} / {@code colonies} are the player's
     * token counts from the score (Factory cubes include Mobile Factories; colonies are Colony domes on Sites, Anchored Bernals' domes are added here).
     */
    public static int politicsVp(GameState g, int pi, int factoryCubes, int claims, int colonies) {
        if (g.assembly == null || g.anarchy || g.war != null && g.players.size() > 1) return 0; // no politics VP in Anarchy, or in a War (unless solitaire)
        Player p = g.players.get(pi);
        return switch (g.assembly.law) {
            case "freedom" -> factoryCubes;
            case "honor" -> gloryChits(g, pi);
            case "unity" -> withDelegate(g, pi).size();
            case "authority" -> claims;
            case "equality" -> {
                int domes = colonies;
                if (StateOps.hasModule(g, "m2")) for (String bk : BernalStack.KEYS) if (BernalStack.isAnchored(p.stacks.get(bk))) domes++;
                yield domes;
            }
            case "individuality" -> hazardLanderTokens(g, pi);
            default -> 0;   // centrist: no VP change
        };
    }

    private static String names(List<String> ids) {
        List<String> n = new ArrayList<>();
        for (String id : ids) n.add(rules().ideology(id).name());
        return String.join(", ", n);
    }
}
