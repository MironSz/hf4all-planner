package com.hf4all.game.bot;

import com.hf4all.game.api.Pendings;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.RuleError;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.MoveState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.StateCopy;
import com.hf4all.game.util.Json;
import com.hf4all.planner.model.Season;
import com.hf4all.planner.rules.MoveRules;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A dry run of the game for one seat: the real engine on a copy of the state with {@link SimHooks} switched on. No Event
 * Rolls (the calendar, seasons and seniority still run), every die takes its best outcome and records the risk it hid,
 * rivals are frozen (they only end their Turns and answer decisions with the first valid choice, passing every auction),
 * and our own research auctions are won at 0. Our own commands pass the {@link Invariants} first (a hard violation
 * refuses them, as on the real channel). The real state is never touched.
 */
public final class Simulator implements GameOps {

    /** Commands one {@link #endTurn} may send before the run is taken for a loop. */
    static final int MAX_COMMANDS_PER_END_TURN = 200;

    private static final Pattern NEED = Pattern.compile("\\(need <= (\\d+)\\)");
    /** A Size Roll's or a reroll's Site name: "Size Roll NAME (need <= s) (mod)", "Buggy re-roll NAME (mod)", "Nanites re-roll NAME". */
    private static final Pattern SIZE_SITE = Pattern.compile("^(?:Size Roll|Buggy re-roll|Nanites re-roll) (.+?)(?: \\(need <= \\d+\\))?(?: \\([+-]\\d+\\))?$");

    private GameState g;
    private final int me;
    private final BotParams params;
    private final Invariants invariants;
    private final List<String> hardViolations = new ArrayList<>();
    private final int startYear;
    private int turns;
    private String lastRefusal;
    /** The top card of every patent deck and contract deck at the start: the cards the player can see. */
    private final Set<String> knownTops = new HashSet<>();
    /** Every card that entered our Hand during the simulation. */
    private final Set<String> acquired = new LinkedHashSet<>();
    private Function<Pendings.View, Cmd> decider = this::defaultDecision;

    public Simulator(GameState real, int me, BotParams params) {
        this.g = copyFor(real, me);
        this.me = me;
        this.params = params;
        this.g.sim.rocketBeltRisk = params.planner.rocketBeltRisk; // GT-10
        this.invariants = new Invariants(params);
        this.startYear = g.year;
        knownTops.addAll(visibleTops(g));
        g.sim.visible.addAll(knownTops);
    }

    /** The top card of every patent deck and contract deck: the cards a player can see. */
    /**
     * Per command of ours the engine accepted on this copy, in order (trials included: the planner marks where a run starts), the
     * decks it took cards from ({@link #decksOf}).
     */
    private final List<Set<String>> executed = new ArrayList<>();

    public List<Set<String>> executed() { return executed; }

    /**
     * The decks command {@code c} takes cards from in position {@code g}: a research's deck and the support decks the bonus
     * supports of its top card come from (I2g); empty for every other command.
     */
    public static Set<String> decksOf(GameState g, Cmd c) {
        Set<String> out = new java.util.TreeSet<>();
        if (!"ops.startAuction".equals(c.cmd()) && !"ops.research".equals(c.cmd())) return out;
        String deck = c.str(0);
        List<String> d = deck == null ? null : g.decks.get(deck);
        if (d == null || d.isEmpty()) return out;
        out.add(deck);
        com.hf4all.game.data.CardDb.CardSide f = com.hf4all.game.data.GameData.get().cards.def(d.get(0)).front();
        if (f.req != null && f.req.gen != null && !f.req.gen.isEmpty()) out.add("generator");
        if (f.req != null && f.req.reactor != null && !f.req.reactor.isEmpty()) out.add("reactor");
        return out;
    }

    public static Set<String> visibleTops(GameState g) {
        Set<String> out = new java.util.TreeSet<>();
        for (List<String> deck : g.decks.values()) if (deck != null && !deck.isEmpty()) out.add(deck.get(0));
        if (g.contracts != null) for (List<String> deck : g.contracts.decks.values()) if (deck != null && !deck.isEmpty()) out.add(deck.get(0));
        return out;
    }

    /** A copy of the game with the simulation hooks on (no Event Rolls, best-outcome dice with the risk record); the real state is untouched. */
    public static GameState copyFor(GameState real, int me) {
        GameState c = Sim.copy(real);
        c.sim = hooks();
        return c;
    }

    private static SimHooks hooks() {
        SimHooks h = new SimHooks();
        h.skipEventRolls = true;
        h.dice = Simulator::bestOutcome;
        return h;
    }

    @Override public GameState state() { return g; }

    @Override public int me() { return me; }

    public BotParams params() { return params; }

    /** Why the last refused command was refused (null when the last command was accepted). */
    @Override public String lastRefusal() { return lastRefusal; }

    @Override public void refuse(String why) { lastRefusal = why; }

    /** What {@link #snapshot} keeps: the copy, the risk record, the acquired cards and the Turn count. */
    public record Snapshot(GameState state, List<SimHooks.RiskEntry> risks, List<String> acquired, int turns) {}

    /** An in-memory deep snapshot of the simulation, to {@link #restore} after a trial. */
    public Snapshot snapshot() {
        long t0 = System.nanoTime();
        Snapshot s = new Snapshot(StateCopy.copy(g), new ArrayList<>(g.sim.risks), new ArrayList<>(acquired), turns);
        Profile.add(Profile.SNAPSHOT, System.nanoTime() - t0);
        return s;
    }

    /** Back to a {@link #snapshot}; the hooks stay the same object and {@code snapshot} stays reusable across trials. */
    public void restore(Snapshot s) {
        long t0 = System.nanoTime();
        SimHooks hooks = g.sim;
        g = StateCopy.copy(s.state());
        g.sim = hooks;
        hooks.risks.clear();
        hooks.risks.addAll(s.risks());
        acquired.clear();
        acquired.addAll(s.acquired());
        turns = s.turns();
        lastRefusal = null;
        Profile.add(Profile.RESTORE, System.nanoTime() - t0);
    }

    /** Our Turns ended in the simulation. */
    public int turnsElapsed() { return turns; }

    /** Years the simulation advanced. */
    public int yearsElapsed() { return g.year - startYear; }

    /** Who answers our own decisions in {@link #endTurn} and {@link #resolvePending}; null restores the default. */
    public void setDecider(Function<Pendings.View, Cmd> decider) { this.decider = decider != null ? decider : this::defaultDecision; }

    /** A card we acquired in the simulation that was not a visible top card: a goal treats it as a generic card (sold for 3, no support value). */
    public boolean isGeneric(String cardId) { return acquired.contains(cardId) && !knownTops.contains(cardId); }

    /** The rolls the simulation passed with the best outcome, with their risk. */
    public List<SimHooks.RiskEntry> risks() { return g.sim.risks; }

    /** The probability that every recorded roll succeeds. */
    public double pSuccess() { return g.sim.pSuccessAll(); }

    /**
     * Run one command on the copy, as {@code InProcessChannel.send} does: a refused command rolls the copy back to its
     * snapshot (the hooks survive, the risks of the refused command are dropped), an engine whose card left the Rocket is pruned.
     * A command of ours (our Turn or our decision) passes the invariants first; a hard violation refuses it.
     */
    @Override public boolean exec(Cmd c) {
        boolean ours = Pendings.seat(g) == me;
        if (ours) {
            String held = StackHolds.veto(g, me, c);
            if (held != null) { lastRefusal = held; return false; }
            for (Invariants.Violation v : invariants.check(g, me, c, c.evidence())) {
                if (!v.hard()) continue;
                lastRefusal = "invariant " + v.rule() + ": " + v.message();
                hardViolations.add(lastRefusal);
                return false;
            }
        }
        Set<String> decks = ours ? decksOf(g, c) : Set.of();
        boolean ok = run(c);
        if (ok && ours) executed.add(decks);
        return ok;
    }

    /**
     * The hard invariant violations our commands hit on this copy, in order ("invariant RULE: message"): a macro-action may
     * survive a refused command (a flight that stops early), so a dry run reads them here.
     */
    public List<String> hardViolations() { return java.util.Collections.unmodifiableList(hardViolations); }

    /** The command on the copy without the invariants (a frozen rival's). */
    private boolean run(Cmd c) {
        SimHooks hooks = g.sim;
        GameState snap = StateCopy.copy(g);
        List<String> handBefore = new ArrayList<>(g.players.get(me).hand);
        int risksBefore = hooks.risks.size();
        try {
            Rpc.call(g, c.cmd(), c.args());
            Movement.pruneEngines(g);
            lastRefusal = null;
        } catch (RuleError ex) {
            g = snap;
            g.sim = hooks;
            while (hooks.risks.size() > risksBefore) hooks.risks.remove(hooks.risks.size() - 1);
            lastRefusal = ex.getMessage();
            return false;
        }
        List<String> rest = new ArrayList<>(handBefore);
        for (String id : g.players.get(me).hand) if (!rest.remove(id)) acquired.add(id);
        return true;
    }

    /**
     * End our Turn and advance the copy until it is our Turn again with no open decision: rivals only end their Turns,
     * open decisions are answered ({@link #resolvePending}). Throws IllegalStateException on a refused command or a loop.
     */
    public void endTurn() {
        int sent = 0;
        if (g.pending != null) sent += resolvePending(MAX_COMMANDS_PER_END_TURN);
        must(Cmd.of("events.endTurn"));
        sent++;
        turns++;
        while (g.gameOver == null && !(g.current == me && g.pending == null)) {
            if (sent >= MAX_COMMANDS_PER_END_TURN) throw loop();
            if (g.pending != null) { sent += resolvePending(MAX_COMMANDS_PER_END_TURN - sent); continue; }
            must(Cmd.of("events.endTurn"));
            sent++;
        }
    }

    /** Answer every open decision (ours by the decider, rivals' as a frozen rival); returns the commands sent. */
    public int resolvePending() { return resolvePending(MAX_COMMANDS_PER_END_TURN); }

    private int resolvePending(int budget) {
        int sent = 0;
        while (g.pending != null && g.gameOver == null) {
            if (sent >= budget) throw loop();
            Pendings.View pv = Pendings.of(g);
            Cmd c = pv.seat() == me ? decider.apply(pv) : rivalDecision(pv);
            must(c);
            sent++;
        }
        return sent;
    }

    private void must(Cmd c) {
        if (!(Pendings.seat(g) == me ? exec(c) : run(c))) throw new IllegalStateException("Simulation: " + c + " refused in year " + g.year + " (seat " + Pendings.seat(g) + "): " + lastRefusal);
    }

    private IllegalStateException loop() {
        return new IllegalStateException("Simulation does not reach seat " + me + "'s Turn: year " + g.year + ", current " + g.current
                + ", pending " + (g.pending != null ? g.pending.type : null) + " after " + MAX_COMMANDS_PER_END_TURN + " commands.");
    }

    /** A frozen rival: passes every auction, else the first valid choice. */
    private static Cmd rivalDecision(Pendings.View pv) {
        if (pv.auction() != null && pv.auction().tied() == null) {
            String pass = "contractAuction".equals(pv.type()) ? "contracts.pass" : "ops.pass";
            for (Pendings.Choice ch : pv.choices()) if (ch.cmd().equals(pass)) return Cmd.of(pass).labeled("frozen rival passes");
        }
        return first(pv);
    }

    /** Our default: our own research auction opened (and held) at 0, a tie won by ourselves, else the first valid choice. */
    private Cmd defaultDecision(Pendings.View pv) {
        Pendings.AuctionView a = pv.auction();
        if (a != null && "auction".equals(pv.type()) && a.initiator() == me) {
            if (a.tied() != null) return Cmd.of(pv.cmd(), a.tied().contains(me) ? me : a.tied().get(0)).labeled("tie");
            if (a.best() < 0) return Cmd.of("ops.bid", 0).labeled("open at 0 (assumed research cost)");
            return Cmd.of("ops.bid", a.best()).labeled("hold");
        }
        return first(pv);
    }

    private static Cmd first(Pendings.View pv) {
        Pendings.Choice ch = pv.choices().get(0);
        return new Cmd(ch.cmd(), Json.GSON.toJsonTree(ch.args()).getAsJsonArray(), "first valid choice", null);
    }

    /* ---------------------------------------------------------------- the dice */

    /** The die the simulation takes for a roll: the best outcome by the roll's label, with its risk recorded. */
    static int bestOutcome(GameState g, String label, Integer player) {
        String l = label == null ? "" : label;
        List<SimHooks.RiskEntry> risks = g.sim.risks;
        if (l.startsWith("Hazard Roll")) { // H7: a 1 loses the stack
            risks.add(new SimHooks.RiskEntry(l, 1.0 / 6, g.move != null && g.move.craft != null ? g.move.craft : "stack"));
            return 6;
        }
        if (l.startsWith("Epic Hazard Roll")) { // a 1 fails the anchoring / elevator / Future
            risks.add(new SimHooks.RiskEntry(l, 1.0 / 6, l));
            return 6;
        }
        if (l.equals("Belt Roll")) { beltRisk(g, l, player); return 1; } // H10: 1 is the mildest severity
        if (l.startsWith("Size Roll") || l.startsWith("Buggy re-roll") || l.startsWith("Nanites re-roll")
                || l.startsWith("Blink Telescope re-roll") || l.startsWith("Beehive")) { // a low roll succeeds: need <= size
            if (g.sim.sizeLosses != null) { // change 274: a laser Operation's Site beyond its expected Claims is lost, rerolls and all
                Matcher s = SIZE_SITE.matcher(l);
                if (l.startsWith("Blink Telescope re-roll") ? g.sim.sizeLosses.contains(SimHooks.FIRST_SITE) : s.find() && g.sim.sizeLosses.contains(s.group(1))) {
                    if (l.startsWith("Size Roll")) risks.add(new SimHooks.RiskEntry(l, 0, "prospect"));
                    return 6;
                }
            }
            Matcher m = NEED.matcher(l);
            double pFail = m.find() ? Math.max(0, (6 - Integer.parseInt(m.group(1))) / 6.0) : 0.5;
            risks.add(new SimHooks.RiskEntry(l, pFail, "prospect"));
            return 1;
        }
        if (l.startsWith("Glitch Roll")) return glitch(g, l, player);
        if (l.startsWith("CME Roll") || l.startsWith("Purge Roll") || l.startsWith("Event Roll")) return 1; // never with the Event Rolls skipped
        risks.add(new SimHooks.RiskEntry(l, 0, "unclassified roll"));
        return 6;
    }

    /**
     * Change 274 (sim-vs-real-09, EXP-01): a laser Operation (one Size Roll per target) in the simulation. Winning every roll credited a
     * Claim on every target while the risk took P(all rolls succeed) - about 0.0004 for four Size 1 and one Size 3 Site, so riskWeight x
     * nearly the whole gain; the truth is P(at least one Claim) 0.80 and about one Claim. Here the Sites in {@code losses} (by name) are lost,
     * so the Claims won are the expected ones, and the Operation's Size Rolls are one roll that fails only when no Site is claimed
     * ({@code pNone}). Seed 87247 g26 replay (d7a7691) Y53 P0: "prospect 5 Sites from Lagrange #623 with the laser 0.049 factory-network
     * +0.164 risk -0.115". The real game rolls its own dice: there it is the plain command.
     */
    public static boolean laserProspect(GameOps ops, Cmd c, Set<String> losses, double pNone) {
        SimHooks h = ops.state().sim;
        if (h == null) return ops.exec(c);
        int from = h.risks.size();
        h.sizeLosses = losses;
        boolean ok;
        try {
            ok = ops.exec(c);
        } finally {
            h.sizeLosses = null;
        }
        if (ok) {
            for (int i = h.risks.size() - 1; i >= from; i--) if ("prospect".equals(h.risks.get(i).what())) h.risks.remove(i);
            if (pNone > 0) h.risks.add(Math.min(from, h.risks.size()), new SimHooks.RiskEntry("Size Rolls of the laser Operation: no Claim", pNone, "prospect"));
        }
        return ok;
    }

    /** H10: the chance that at least one card of the moving stack fails the Belt Roll (severity above its rad-hardness). */
    private static void beltRisk(GameState g, String label, Integer player) {
        MoveState m = g.move;
        Player p = g.players.get(player != null ? player : g.current);
        // GT-10: the moving Rocket's craft key is null (Movement.craftKey) - its Belt Rolls read "no moving stack", risk 0 (m1-s73047: 200 of
        // 206 Belt Rolls of the plans; r5-s73047 P0 Y57: four belts on the way home at P(all succeed) 1.000, the roll ablated the GW's radiator)
        Stack s = m == null ? null : m.craft != null ? p.stacks.get(m.craft) : g.sim != null && g.sim.rocketBeltRisk ? com.hf4all.game.engine.Movement.craftStack(p, m) : null;
        if (s == null) { g.sim.risks.add(new SimHooks.RiskEntry(label, 0, "no moving stack")); return; }
        Season season = Season.valueOf(StateOps.season(g).toUpperCase(Locale.ROOT));
        int shield = Contracts.shieldedBy(g, p); // Shielded: -2 per copy (4B2f), as in Movement.step
        Set<String> atRisk = new TreeSet<>();
        int net = Math.max(0, m.net);
        double pFail = BeltRisk.pFail(s.cards, roll -> {
            int sev = MoveRules.beltSeverity(roll, net, season);
            return shield > 0 ? Math.max(0, sev - shield) : sev;
        }, atRisk);
        g.sim.risks.add(new SimHooks.RiskEntry(label, pFail, atRisk.isEmpty() ? "nothing" : String.join(", ", atRisk)));
    }

    /**
     * Glitch Roll: every card Colocated with the glitched stack whose rad-hardness equals the roll is decommissioned
     * ({@code Actions.glitchRoll}). The harmless value is one no such card has; the risk is the share of values that hit one.
     */
    private static int glitch(GameState g, String label, Integer player) {
        Player p = g.players.get(player != null ? player : g.current);
        Set<String> nodes = new HashSet<>();
        for (String k : StateOps.STACKS) { Stack s = p.stacks.get(k); if (s != null && s.glitch) nodes.add(StateOps.stackNode(p, k)); }
        Set<Integer> hit = new HashSet<>();
        Set<String> atRisk = new TreeSet<>();
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null || !nodes.contains(StateOps.stackNode(p, k))) continue;
            for (CardInst c : s.cards) {
                if (k.equals("leo") && c.crew != null) continue; // as in Actions.glitchRoll
                CardStats st = Cards.stats(c);
                if (st.rad != null && st.rad >= 1 && st.rad <= 6) { hit.add(st.rad); atRisk.add(st.name != null ? st.name : c.id); }
            }
        }
        int v = 6;
        while (v > 1 && hit.contains(v)) v--;
        // Change 220 (SVR-01): a value that takes the glitched stack's last engine strands it - its whole path is at stake, not one card
        // to the Hand (change 134 prices a "Glitch Roll" on the action's gain only); the planner prices any other label on the stake.
        Set<Integer> strand = new TreeSet<>();
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null && s.glitch && !k.equals("leo")) strand.addAll(com.hf4all.game.bot.goals.RocketKit.strandingRads(g, p.idx, s, StateOps.stackNode(p, k)));
        }
        strand.retainAll(hit);
        g.sim.risks.add(new SimHooks.RiskEntry(label, (hit.size() - strand.size()) / 6.0, atRisk.isEmpty() ? "nothing" : String.join(", ", atRisk)));
        if (!strand.isEmpty()) g.sim.risks.add(new SimHooks.RiskEntry("Stranding " + label, strand.size() / 6.0, "the stack's last engine (rad " + strand + ")"));
        return v;
    }
}
