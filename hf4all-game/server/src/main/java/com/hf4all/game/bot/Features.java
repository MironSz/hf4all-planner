package com.hf4all.game.bot;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Isobank;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The normalized position of one player (layer 1 of the bot): the ~30 features every project and decision table reads,
 * computed from the {@link GameState} alone. Money, cubes, the calendar, the spacecraft with their engines and fuel, the
 * timepiece and the default chit, the contract in progress, the Sites with their stock projection, the Laws in force and
 * the rivals' positions.
 */
public final class Features {

    /** A stack of the player that can fly or carry: where it is, its masses, fuel and engines. */
    public record Ship(String key, String node, boolean atBank, int dryMass, int fuelSteps, int wetStep, String weightClass, boolean hasCrew,
                       boolean anchored, boolean bernalCard, List<Engines.Handle> engines, boolean movedThisTurn) {
        /** The best net thrust of a usable engine, or 0. */
        public int bestNet() { int n = 0; for (Engines.Handle h : engines) n = Math.max(n, h.net()); return n; }
    }

    /** A Site with a Claim, Factory or Colony: who holds it and what a Factory of its type is worth now and after one more of the same type. */
    public record Target(String node, String name, String spec, int size, int water, Integer claim, boolean factory, boolean colony, boolean busted,
                         int stockNow, int stockAfterOwnBuild) {}

    /** The contract in progress. */
    public record ContractNow(String id, String side, String name, int deadline, boolean late, boolean defaulted, int debt, int vp, int steps,
                              int stepsDone, boolean reached, boolean ret, String where, Integer cardIdx) {}

    public final int pi;
    public final int year;
    public final int yearsLeft;
    public final int cyclePos;
    public final String season;
    /** Next year's Sunspot space has an Event Roll in the yellow season: Budget Cuts are possible (WNIOSKI 12). */
    public final boolean budgetCutsNextYear;
    /** Next year's Sunspot space has an Event Roll in the red season: a Solar Flare is possible (K2d). */
    public final boolean flareNextYear;
    public final boolean endgame;
    public final int aquas;
    public final int isotopesAtBank;
    public final int sellableCards;
    /** Aquas + 10 x Isotopes at the Bank + 3 x the Hand cards that can be sold (WNIOSKI 14). */
    public final int cash;
    public final int patentHand;
    /** The Hand's card names (for the log). */
    public final List<String> handNames;
    public final int cubesInUse;
    public final int cubesFree;
    public final int claims;
    public final int factories;
    public final int colonies;
    public final boolean firstPlayer;
    public final String bankNode;
    public final String homeKey;
    public final boolean hasHome;
    public final boolean timepieceFree;
    public final boolean holdsDefaultChit;
    public final ContractNow contract;
    public final List<Ship> ships;
    public final List<Target> targets;
    public final List<String> activeLaws;
    public final boolean anarchy;
    public final int finaoCost;
    public final int projectedVp;
    /** Per rival: their projected VP. */
    public final Map<Integer, Integer> rivalVp;
    /** Per rival: the Spaces of their stacks (key -> node). */
    public final Map<Integer, Map<String, String>> rivalStacks;
    /** The Home Orbits taken by an Anchored Bernal of anyone (node -> owner). */
    public final Map<String, Integer> homeOrbitsTaken;

    private Features(GameState g, int pi) {
        GameData data = GameData.get();
        GameMap map = data.map;
        Player p = g.players.get(pi);
        this.pi = pi;
        year = g.year;
        yearsLeft = g.config.cycles * 12 - g.year;
        cyclePos = g.cyclePos;
        season = StateOps.season(g);
        int next = (g.cyclePos + 1) % 12;
        budgetCutsNextYear = data.rules.cycle.get(next).event() && "yellow".equals(data.rules.seasonAt(next));
        flareNextYear = flareNextYear(g);
        endgame = yearsLeft <= 12;
        aquas = p.aquas;
        isotopesAtBank = Isobank.bank(p);
        int sell = 0;
        for (String id : p.hand) if (!Contracts.isContract(id) && Operations.freeMarketBlock(data.cards.def(id)) == null) sell++;
        sellableCards = sell;
        cash = aquas + 10 * isotopesAtBank + 3 * sellableCards;
        patentHand = Contracts.patentHand(p);
        List<String> hn = new ArrayList<>();
        for (String id : p.hand) hn.add(Contracts.isContract(id) ? Contracts.name(g, id) + "*" : data.cards.def(id).front().name);
        handNames = hn;
        cubesInUse = Politics.cubesInUse(g, pi);
        cubesFree = Politics.CUBES - cubesInUse;
        StateOps.Counts c = StateOps.counts(g, pi);
        claims = c.claims();
        factories = c.factories();
        colonies = c.colonies();
        firstPlayer = g.firstPlayer == pi;
        bankNode = StateOps.bankNode(p);
        homeKey = BernalStack.homeKey(p);
        hasHome = homeKey != null;
        timepieceFree = g.contracts == null || p.contract == null;
        holdsDefaultChit = Contracts.holdsChit(g, pi);
        contract = contractNow(g, p);
        anarchy = g.anarchy;
        finaoCost = com.hf4all.game.engine.Actions.finaoCost(g, p);
        activeLaws = g.assembly == null ? List.of() : Politics.lawsInForce(g, pi);
        projectedVp = com.hf4all.game.engine.Events.score(g, pi).total;
        Map<Integer, Integer> rv = new LinkedHashMap<>();
        Map<Integer, Map<String, String>> rs = new LinkedHashMap<>();
        for (Player q : g.players) {
            if (q.idx == pi) continue;
            rv.put(q.idx, com.hf4all.game.engine.Events.score(g, q.idx).total);
            Map<String, String> st = new LinkedHashMap<>();
            for (String k : StateOps.STACKS) if (q.stacks.get(k) != null) st.put(k, StateOps.stackNode(q, k));
            rs.put(q.idx, st);
        }
        rivalVp = rv;
        rivalStacks = rs;
        Map<String, Integer> taken = new LinkedHashMap<>();
        for (Player q : g.players) for (String k : BernalStack.KEYS) {
            Stack s = q.stacks.get(k);
            if (BernalStack.isAnchored(s)) taken.put(s.node, q.idx);
        }
        homeOrbitsTaken = taken;
        // The ships: engines are read through a copy where this player is current (the views are for the current player).
        GameState mine = g.current == pi && g.move == null && g.pending == null ? g : Sim.asCurrent(g, pi);
        List<Ship> sh = new ArrayList<>();
        for (String k : List.of("rocket", BernalStack.KALPANA, BernalStack.STANFORD, "freighter", "out1", "out2")) {
            Stack s = p.stacks.get(k);
            if (s == null || s.cards.isEmpty()) continue;
            boolean crew = s.cards.stream().anyMatch(x -> x.crew != null && x.crew.equals(p.crew));
            boolean anchored = BernalStack.isAnchored(s);
            int dry = s.fuel != null ? s.fuel.dry : Math.max(1, StateOps.cargoMass(p, k));
            int fuel = FuelTrack.fuelSteps(s.fuel);
            int wet = s.fuel != null ? s.fuel.wet : FuelTrack.massToStep(dry);
            List<Engines.Handle> eng = anchored || k.startsWith("out") || k.equals("freighter") ? List.of() : Engines.of(mine, k);
            sh.add(new Ship(k, s.node, StateOps.atBank(p, s.node), dry, fuel, wet, FuelTrack.weightClass(wet).name(), crew, anchored,
                    BernalStack.holdsCard(s), eng, StateOps.hasMoved(g, k)));
        }
        ships = sh;
        // Sites in play with the stock projection after a Factory of our own of that type (WNIOSKI 3).
        List<Target> tg = new ArrayList<>();
        int[] price = data.rules.stockPrice;
        for (String id : StateOps.siteIds(g)) {
            Site st = g.sites.get(id);
            GameMap.Node n = map.node(id);
            if (n == null || (st.claim == null && !st.busted)) continue;
            int count = StateOps.factoryCount(g, n.spec);
            int now = price[Math.min(count, price.length - 1)];
            int after = price[Math.min(count + (st.factory && st.claim != null && st.claim == pi ? 0 : 1), price.length - 1)];
            tg.add(new Target(id, n.name, n.spec, n.size, n.water, st.claim, st.factory, st.colony, st.busted, now, after));
        }
        targets = tg;
    }

    private static ContractNow contractNow(GameState g, Player p) {
        if (g.contracts == null || p.contract == null) return null;
        ContractRec r = p.contract;
        CardDb.ContractSide cs = Contracts.side(r.id, r.side);
        Contracts.Dest d = Contracts.dest(r.id, r.side);
        StateOps.CrewLoc loc = Contracts.locate(p, r.id);
        return new ContractNow(r.id, r.side, cs.name, r.deadline, r.isLate(), r.isDefault(), Contracts.debt(r), cs.vp, d.steps(), r.stepsDone(),
                Boolean.TRUE.equals(r.reached), d.ret(), loc == null ? "hand" : loc.key(), loc == null ? null : loc.idx());
    }

    public static Features of(GameState g, int pi) { return new Features(g, pi); }

    /** Does next year's Sunspot space have an Event Roll in the red season (a Solar Flare is possible, K2)? */
    public static boolean flareNextYear(GameState g) {
        var rules = GameData.get().rules;
        int next = (g.cyclePos + 1) % 12;
        return rules.cycle.get(next).event() && "red".equals(rules.seasonAt(next));
    }

    public Ship ship(String key) {
        for (Ship s : ships) if (s.key().equals(key)) return s;
        return null;
    }

    /** The stack holding the player's own Crew (Bank stack, Rocket...), or null when the Crew is lost. */
    public Ship crewShip() {
        for (Ship s : ships) if (s.hasCrew()) return s;
        return null;
    }

    /** The stock price a Factory of {@code spec} would have after one more Factory of ours of that type. */
    public int stockAfterOwnBuild(String spec, GameState g) {
        int[] price = GameData.get().rules.stockPrice;
        return price[Math.min(StateOps.factoryCount(g, spec) + 1, price.length - 1)];
    }

    /** A short one-line summary for the decision log. */
    public String summary() {
        return "Y" + year + " " + season + " left=" + yearsLeft + " aquas=" + aquas + " cash=" + cash + " hand=" + patentHand + " cubesFree=" + cubesFree
                + " home=" + (hasHome ? homeKey + "@" + bankNode : "none") + " timepiece=" + (timepieceFree ? "free" : "busy")
                + (contract != null ? " contract=" + contract.name() + "[" + contract.stepsDone() + "/" + contract.steps() + (contract.ret() ? "+ret" : "") + "@" + contract.where() + " dl=" + contract.deadline() + "]" : "")
                + " vp=" + projectedVp + " handCards=" + handNames + " ships=" + ships.stream().map(s -> s.key() + "@" + s.node() + (s.hasCrew() ? "+crew" : "") + " net" + s.bestNet() + " fuel" + s.fuelSteps()).toList();
    }

    /** The Crew card of the player (in any of their stacks), or null. */
    public static CardInst crewCard(Player p) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (c.crew != null && c.crew.equals(p.crew)) return c;
        }
        return null;
    }
}
