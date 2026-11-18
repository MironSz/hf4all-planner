package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.ContractEvaluator;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.ContractStepLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * CT-01 (contracts session, the user's order of 2026-11-14): fulfil the Module 4 contract we hold, the strategic goal {@code contract}, planned
 * as the committed project {@code contract} ({@link ProjectDefs}). Its stages, each worth {@code unit = stake / stages}:
 * <ol>
 *   <li>the card boosted from the Hand to the Bank (LEO, or the anchored Home Bernal; into the Rocket when it stands there): {@link BoostLeaf};</li>
 *   <li>the card loaded into the Rocket: the Rocket flown to the Bank ({@link FlightLeaf}) and the card handed over ({@link TransferLeaf});</li>
 *   <li>one per destination step: the Rocket flown to the step's best Space ({@link ContractEvaluator}'s target), the step announced (a free action
 *       of {@link ContractStepLeaf});</li>
 *   <li>"& Return": the Rocket flown back to the Bank, the contract fulfilled there.</li>
 * </ol>
 * {@code distance = unit x stages left + turns(the flight to the next place)}; {@code stake = VP + implantVp x new implant kinds + defaultVp} (a contract
 * not fulfilled defaults: the user's -5 VP). The Crew is a card like any other (LOOP-RULES rule 10): nothing here waits for it.
 */
public final class ContractGoal implements Goal {

    public static final String ID = "contract";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public ContractGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    /** The contract we hold and can still fulfil (not a default contract), with the contract plans on. */
    public static ContractRec held(GameState g, int me, BotParams params) {
        if (!params.contractPlans.enabled || params.contractPlans.never || g.contracts == null) return null;
        ContractRec r = g.players.get(me).contract;
        return r == null || r.isDefault() ? null : r;
    }

    @Override public boolean active(GameState g, int me) { return held(g, me, params) != null; }

    @Override public double importance(GameState g, int me) { return waitsForHome(g, me, params) ? 0 : params.contractPlans.priority; }

    /** OT-01: set while a contract is valued on the position as if won ({@code GoalBot.contractPlanValue}): its plan is planned there as after the Home Bernal. */
    public static final ThreadLocal<Boolean> AS_WON = ThreadLocal.withInitial(() -> false);

    /**
     * OT-01 (opening-tempo, {@code opening.contractAfterHome}): the contract we hold waits for the Home Bernal - no boost of its card, no trip, no
     * committed project before the anchoring (Module 2 games). Its advance is the Bernal's ({@code opening.contractLoan}); the Crew stays in LEO
     * and rides the Bernal through the belt (with the Crew away in its Rocket the Bernal Stack crossed alone at a belt loss of 0.67-0.83, after
     * waiting 5-13 years for another season: m1-s69903 P0 Y22-Y35, m2-s73784 P0 Y24-Y34, m1-s83469 P1 Y26-Y35).
     */
    public static boolean waitsForHome(GameState g, int me, BotParams params) {
        return params.opening.contractAfterHome && !AS_WON.get() && StateOps.hasModule(g, "m2") && !com.hf4all.game.engine.BernalStack.hasHome(g.players.get(me));
    }

    @Override public Set<String> boostsTo() { return Set.of(BoostLeaf.NAME, FlightLeaf.NAME, TransferLeaf.NAME, RefuelLeaf.NAME, AquasLeaf.NAME, ContractStepLeaf.NAME); }

    /** Where the contract card is. */
    enum Where { HAND, BANK, ROCKET, AWAY }

    static Where where(Player p, ContractRec r) {
        StateOps.CrewLoc at = Contracts.locate(p, r.id);
        if (at == null) return Where.HAND;
        if ("rocket".equals(at.key())) return Where.ROCKET;
        return StateOps.atBank(p, at.node()) ? Where.BANK : Where.AWAY;
    }

    /** New implant kinds (cybernetics icons not yet in the portfolio) the contract side gives. */
    public static int newKinds(GameState g, int me, String id, String side) {
        CardDb.ContractSide cs = Contracts.side(id, side);
        if (cs.icons == null) return 0;
        Set<String> have = Contracts.portfolio(g, g.players.get(me));
        int n = 0;
        for (String icon : new java.util.LinkedHashSet<>(cs.icons)) if (!have.contains(icon)) n++;
        return n;
    }

    /** The VP at stake: the contract's VP, the new implant kinds, the default avoided, the TW it unlocks (GT-01). */
    double stake(GameState g, int me, ContractRec r) {
        CardDb.ContractSide cs = Contracts.side(r.id, r.side);
        return cs.vp + params.contractPlans.implantVp * newKinds(g, me, r.id, r.side) + params.contractPlans.defaultVp + twUnlock(g, me, r.id, r.side, params);
    }

    /**
     * GT-01: {@code contractPlans.twUnlockVp} when contract {@code id} on {@code side}, fulfilled, lifts Module 4's bar on our TW (4C7e): a
     * gold-side or an Exodus contract, none of ours completed yet, a GW of ours in space on its Black-Side whose promotion the engine
     * refuses only for the contract - and not the one that scraps the GW (Daedalus Starship Research). Else 0.
     */
    public static double twUnlock(GameState g, int me, String id, String side, BotParams params) {
        if (params.contractPlans.twUnlockVp <= 0 || !com.hf4all.game.engine.Augmentations.on(g)) return 0;
        if (Currency.yearsLeft(g) < params.contractPlans.twUnlockMinYears) return 0;
        Player p = g.players.get(me);
        if (Contracts.hasGoldOrExodus(p)) return 0;
        if (!"r".equals(side) && !Contracts.EXODUS.equals(Contracts.deckOf(id))) return 0;
        if ("M4N232".equals(id) && "r".equals(side)) return 0;
        CardInst gw = GwRocketGoal.gwCard(g, me);
        if (gw == null || !"b".equals(gw.side)) return 0;
        // the engine asks for the contract (4C7e) and it is the last thing it asks for: with it the promotion's block is gone. With
        // "Promotions without implants" nothing is asked (0b5ba89a, the user's ruling of 2026-11-17); with implants the 4 augmentations too.
        if (GwProject.twBar(g, me) == null) return 0;
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        Player cp = c.players.get(me);
        if (cp.enterprises == null) cp.enterprises = new java.util.ArrayList<>();
        cp.enterprises.add(new com.hf4all.game.model.Enterprise(id, side));
        return GwProject.twBar(c, me) == null ? params.contractPlans.twUnlockVp : 0;
    }

    static int stagesTotal(ContractRec r) {
        Contracts.Dest d = Contracts.dest(r.id, r.side);
        return 2 + d.steps() + (d.ret() ? 1 : 0);
    }

    static int stagesLeft(Player p, ContractRec r) {
        Contracts.Dest d = Contracts.dest(r.id, r.side);
        boolean reached = Boolean.TRUE.equals(r.reached) || r.stepsDone() >= d.steps();
        int left = (reached ? 0 : d.steps() - r.stepsDone()) + (d.ret() || reached ? 1 : 0);
        if (reached && !d.ret()) left = 1;
        return switch (where(p, r)) {
            case HAND -> 2 + left;
            case BANK, AWAY -> 1 + left;
            case ROCKET -> left;
        };
    }

    @Override public double distance(GameState g, int me) {
        ContractRec r = held(g, me, params);
        if (r == null) return 0;
        Player p = g.players.get(me);
        double unit = stake(g, me, r) / stagesTotal(r);
        return unit * stagesLeft(p, r) + cur.turns(next(g, me, r).turns);
    }

    /**
     * The next flight of the plan and its price in Turns (0 when the next stage needs no flight; 10 when none is found); {@code assemble}: the
     * Rocket is assembled at the Bank first with the contract card (the Crew's Rocket, {@link RocketKit#assemble}).
     */
    record Next(String to, RoutePlan route, int tanks, double turns, String why, boolean assemble) {}

    private Next next(GameState g, int me, ContractRec r) {
        if (ctx == null) return new Next(null, null, 0, 0, "no context", false);
        java.util.Map<Object, Object> m = ctx.memo();
        Object key = List.of("contractNext", me, RocketKit.stateKey(g, me), g.cyclePos, r.stepsDone(), String.valueOf(r.reached), where(g.players.get(me), r).name());
        if (m != null && m.containsKey(key)) return (Next) m.get(key);
        Next out = compute(g, me, r);
        if (m != null) m.put(key, out);
        return out;
    }

    private static final int NO_WAY = 10;

    private Next compute(GameState g, int me, ContractRec r) {
        Player p = g.players.get(me);
        Stack rocket = p.stacks.rocket;
        String bank = StateOps.bankNode(p);
        Contracts.Dest d = Contracts.dest(r.id, r.side);
        boolean reached = Boolean.TRUE.equals(r.reached) || r.stepsDone() >= d.steps();
        Where w = where(p, r);
        boolean noRocket = rocket == null || rocket.cards.isEmpty();
        boolean rocketHome = !noRocket && bank.equals(rocket.node);
        int years = Math.max(1, r.deadline - g.year);
        try {
            switch (w) {
                case AWAY -> { return new Next(null, null, 0, NO_WAY, "the card is away from the Bank outside the Rocket", false); }
                case HAND -> { // boosted first (this goal's boost ask), then flown as from the Bank
                    // CT-06: the Crew's Rocket away - it comes home for the card first (the boost waits for it: into the Rocket at the Bank)
                    StateOps.CrewLoc crew = RocketKit.crew(g, me);
                    if (crew != null && "rocket".equals(crew.key()) && !rocketHome && !noRocket) {
                        Next home = toBank(g, me, "the Rocket home for the contract card");
                        return home.route() == null ? home : new Next(home.to(), home.route(), 0, home.turns() + params.contractPlans.tripTurnsGuess, home.why(), false);
                    }
                    ContractEvaluator.Eval ev = ctx.evaluator().evaluate(g, me, r.id, r.side, years, 0);
                    if (!ev.ok()) return new Next(null, null, 0, NO_WAY, ev.why(), false);
                    return new Next(null, null, 0, ev.turnsTotal(), "after the boost: " + ev.summary(), false);
                }
                case BANK -> {
                    if (noRocket || rocketHome) { // the Rocket assembled with the card at the Bank, then the first step's flight
                        ContractEvaluator.Eval ev = ctx.evaluator().evaluate(g, me, r.id, r.side, years, 0);
                        if (!ev.ok() || ev.legs().isEmpty() || ev.targets().isEmpty()) return new Next(null, null, 0, NO_WAY, ev.why(), false);
                        return new Next(ev.targets().get(0), ev.legs().get(0), ev.fuelTanks(), ev.turnsTotal(), ev.summary(), true);
                    }
                    return toBank(g, me, "the Rocket to the Bank for the contract");
                }
                default -> { // in the Rocket
                    if (reached) return rocketHome ? new Next(null, null, 0, 0, "at the Bank: fulfil", false) : toBank(g, me, "the contract home (& Return)");
                    ContractEvaluator.Eval ev = ctx.evaluator().evaluate(g, me, r.id, r.side, years, 0);
                    if (!ev.ok() || ev.legs().isEmpty() || ev.targets().isEmpty()) return new Next(null, null, 0, NO_WAY, ev.why(), false);
                    return new Next(ev.targets().get(0), ev.legs().get(0), ev.fuelTanks(), ev.turnsTotal(), ev.summary(), false);
                }
            }
        } catch (RuntimeException e) {
            return new Next(null, null, 0, NO_WAY, "error: " + e.getMessage(), false);
        }
    }

    private Next toBank(GameState g, int me, String why) {
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship == null) return new Next(null, null, 0, NO_WAY, "no ship", false);
        RoutePlan back = RocketKit.returnToBank(g, me, ctx, ship, params.factoryNetwork.maxFuelTanks);
        if (back == null) return new Next(null, null, 0, NO_WAY, "no way to the Bank", false);
        return new Next(StateOps.bankNode(g.players.get(me)), back, 0, RoutePrice.of(g, me, ctx, ship, params).turns(back), why, false);
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        ContractRec r = held(g, me, params);
        if (r == null || g.current != me || g.move != null || g.pending != null) return out;
        if (waitsForHome(g, me, params)) return out; // OT-01: the Home Bernal first
        Player p = g.players.get(me);
        for (Contracts.FulfillOpt f : Contracts.fulfillOptions(g, p))
            if (f.ok()) out.add(Asks.to(this, params, ContractStepLeaf.NAME, java.util.Map.of(), "contract: announce step " + (f.step() + 1) + "/" + f.steps()
                    + (f.reached() ? " (back at the Bank: fulfilled)" : "")));
        Where w = where(p, r);
        Stack rocket = p.stacks.rocket;
        String bank = StateOps.bankNode(p);
        boolean rocketHome = rocket != null && !rocket.cards.isEmpty() && bank.equals(rocket.node);
        if (w == Where.HAND) {
            if (r.isLate()) return out; // a late contract cannot be boosted (4B5c)
            String to = BernalStack.hasHome(p) ? "home" : "leo";
            out.add(Asks.boost(this, params, List.of(r.id), to, rocketHome ? "rocket" : null, 0, "boost the contract " + Contracts.side(r.id, r.side).name));
            int need = boostCost(g, me, r);
            if (p.aquas < need) out.add(Asks.aquas(this, params, need, g.year + 1, "the boost of the contract"));
        }
        if (StateOps.hasMoved(g, "rocket")) return out;
        Next n = next(g, me, r);
        if (n.route() != null && n.to() != null) {
            String id = r.id;
            FlightLeaf.Plan plan = n.assemble() ? FlightLeaf.Plan.of(n.route(), n.tanks(), ci -> id.equals(ci.id)) : FlightLeaf.Plan.of(n.route(), n.tanks(), null);
            out.add(Asks.flight(this, params, "rocket", n.to(), null, plan, "contract: " + n.why()));
            out.add(Asks.refuel(this, params, "rocket", java.util.Map.of(), "refuel for the contract's flight"));
        }
        return out;
    }

    /** What boosting the card costs (its Mass x the boost factor, to the Home Bernal x its factor), roughly. */
    private static int boostCost(GameState g, int me, ContractRec r) {
        Integer mass = Contracts.side(r.id, r.side).mass;
        try {
            return com.hf4all.game.engine.Operations.boostFactor(g, g.players.get(me)) * (mass == null ? 1 : mass) * (BernalStack.hasHome(g.players.get(me)) ? BernalStack.HOME_BOOST_FACTOR : 1);
        } catch (RuntimeException e) {
            return 2 * (mass == null ? 1 : mass);
        }
    }

    /** The contract card is never spare. */
    @Override public Set<String> reservedCards(GameState g, int me) {
        ContractRec r = held(g, me, params);
        return r == null ? Set.of() : Set.of(r.id);
    }

    @Override public Set<Integer> reservedUids(GameState g, int me) {
        ContractRec r = held(g, me, params);
        if (r == null) return Set.of();
        Player p = g.players.get(me);
        StateOps.CrewLoc at = Contracts.locate(p, r.id);
        if (at == null) return Set.of();
        CardInst c = p.stacks.get(at.key()).cards.get(at.idx());
        return c.uid == null ? Set.of() : Set.of(c.uid);
    }

    @Override public String status(GameState g, int me) {
        ContractRec r = held(g, me, params);
        if (r == null) return null;
        Player p = g.players.get(me);
        Next n = next(g, me, r);
        return String.format(java.util.Locale.ROOT, "%s (%s) deadline Y%d%s, card %s, stages %d/%d, next %s: %s", Contracts.side(r.id, r.side).name, r.side, r.deadline,
                r.isLate() ? " LATE" : "", where(p, r), stagesLeft(p, r), stagesTotal(r), n.to() == null ? "-" : com.hf4all.game.data.GameData.get().map.name(n.to()), n.why());
    }

    /**
     * The project's end: the contract fulfilled (a new enterprise), or only its free fulfilment left (the plan's last Turn announces it; the
     * real Turn does at its end, {@code GoalBot.fulfilContract}).
     */
    public static java.util.function.Predicate<GameState> done(GameState start, int me) {
        Player p0 = start.players.get(me);
        int ent = p0.enterprises == null ? 0 : p0.enterprises.size();
        String id = p0.contract == null ? null : p0.contract.id;
        return s -> {
            Player p = s.players.get(me);
            if ((p.enterprises == null ? 0 : p.enterprises.size()) > ent) return true;
            ContractRec r = p.contract;
            if (r == null || id == null || !id.equals(r.id) || r.isDefault()) return false;
            Contracts.Dest d = Contracts.dest(r.id, r.side);
            boolean last = Boolean.TRUE.equals(r.reached) || (!d.ret() && r.stepsDone() == d.steps() - 1) || (d.ret() && r.stepsDone() >= d.steps());
            if (!last) return false;
            for (Contracts.FulfillOpt f : Contracts.fulfillOptions(s, p)) if (f.ok()) return true;
            return false;
        };
    }
}
