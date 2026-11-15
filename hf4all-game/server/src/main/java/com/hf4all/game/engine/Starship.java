package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.Rules;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.IsobankState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.StarshipState;
import com.hf4all.game.util.Fmt;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Module 4 (Exodus) desperation starshots and Project Exodus scoring (4D3, 4E1-4E4; the blue-font rules, with Modules 1 and 2; Module 3 combat and the combined Interstellar game are not played).
 *
 * <p>A player with an augmented Colonist at the isobank Bernal launches the starship as a free action when an Operational TW thruster is there, the isototal reaches the DESPERATION
 * MIN of the Exodus Fueling Table and (outside War and Anarchy) someone has completed an Exodus contract. Players with augmented Colonists there choose passengers in turn order;
 * the passenger with the most Isotopes in their isovault is the commander (the isobanker breaks ties). The starship Stack ({@code Player.Stacks.starship}, the commander's) flies on the
 * commander's Turn through the ordinary movement ({@code MoveState.craft = "starship"}): net thrust 1 (2 with an afterburn that costs 1 Isotope of the commander's isovault), 3 Bonus Pivots,
 * no landing, Hazard Rolls unless a player pays 1 Isotope at their Bank. It takes one of the Ad Astra exits (the Jupiter-Sol-Jupiter one after two Turns at the solar oberth), which
 * freezes it; launching causes Exodus Anarchy and the last Seniority Disk goes 9 years ahead.
 */
public final class Starship {

    private Starship() {}

    public static final String KEY = "starship";
    private static final String OBERTH = "1486";
    /** The Exodus Fueling Table (4E3), by player count 1..6: DESPERATION MIN = the Reckless row's lower end, the Crisis and Max rows' lower ends. */
    static final int[] MIN = {6, 11, 16, 21, 24, 28}, CRISIS = {12, 23, 32, 41, 49, 56}, MAX = {18, 34, 49, 62, 73, 84};
    /** VP of 1st / 2nd / 3rd place by level: 1 Reckless, 2 Crisis, 3 Max. */
    static final int[][] RANK_VP = {{0, 0, 0}, {6, 3, 1}, {12, 6, 3}, {18, 9, 4}};

    public static boolean enabled(GameState g) { return Isobank.enabled(g) && !Isobank.noIsobank(g); } // no starship without the isobank

    public static boolean launched(GameState g) { return g.starship != null; }

    /** Launched and not yet exited: the Exodus Anarchy lasts (also when the starship was decommissioned, 4D3i). */
    public static boolean flying(GameState g) { return g.starship != null && !"exited".equals(g.starship.phase); }

    /** The starship token is on the map (flying or waiting at the solar oberth). */
    public static boolean onMap(GameState g) { return g.starship != null && ("flying".equals(g.starship.phase) || "oberth".equals(g.starship.phase)); }

    /** Cleanup of the holder's Stacks (4D3i): the starship is decommissioned when its Stack is empty or its propulsion TW thruster no longer exists. */
    static void afterCleanup(GameState g, Player p) {
        StarshipState st = g.starship;
        if (st == null || !onMap(g) || p.stacks.starship == null) return;
        boolean gone = p.stacks.starship.cards.isEmpty();
        if (!gone && st.twUid != null) gone = !twExists(g, st.twUid);
        if (gone) lose(g, p, p.stacks.starship.cards.isEmpty() ? "no passenger is left aboard" : "its TW thruster is gone");
    }

    /** How many Colonists of the player ride the starship (in the commander's Stack, or frozen after the exit). */
    public static int aboard(GameState g, Player p) {
        StarshipState st = g.starship;
        if (st == null || "lost".equals(st.phase)) return 0;
        int n = 0;
        for (int pi : st.passengers) if (pi == p.idx) n++;
        return n;
    }

    private static boolean twExists(GameState g, int uid) {
        for (Player q : g.players) for (String k : StateOps.STACKS) {
            Stack s = q.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.uid != null && c.uid == uid && Isotope.isGw(c) && Promotion.isPromoted(c)) return true;
        }
        return false;
    }

    private static void lose(GameState g, Player p, String why) {
        StarshipState st = g.starship;
        Dice.log(g, "The STARSHIP IS DECOMMISSIONED (" + why + "): the medallions are lost and Anarchy continues (4D3i).", p.idx, "bad");
        st.phase = "lost";
        st.commander = null;
        st.propulsion = null;
        p.stacks.starship = null;
    }

    /** The fueling level of an isototal for this player count: 0 no launch, 1 Reckless, 2 Crisis, 3 Max (4E3). */
    public static int level(GameState g, int isototal) {
        int i = Math.min(Math.max(g.players.size(), 1), 6) - 1;
        return isototal >= MAX[i] ? 3 : isototal >= CRISIS[i] ? 2 : isototal >= MIN[i] ? 1 : 0;
    }

    public static int desperationMin(GameState g) { return MIN[Math.min(Math.max(g.players.size(), 1), 6) - 1]; }

    public static String levelName(int level) { return switch (level) { case 1 -> "Reckless"; case 2 -> "Crisis"; case 3 -> "Max"; default -> "No launch"; }; }

    /* ---------------------------------------------------------------------------------------------- what is at the isobank */

    /** An Operational TW thruster (a promoted GW card with its supports, no afterburn) of a player at a Space: its owner and base thrust (B2d). */
    public record Tw(int pi, String key, int idx, int base, String name) {}

    /** The TW thruster at the Space with the highest base thrust, or null (4D3a). */
    public static Tw bestTw(GameState g, String node) {
        Tw best = null;
        for (Player q : g.players) {
            for (String k : StateOps.STACKS) {
                Stack s = q.stacks.get(k);
                if (s == null || !node.equals(StateOps.stackNode(q, k))) continue;
                Cards.Analysis an = Cards.analyze(s.cards, GameData.get().map.zoneOf(node));
                for (int i = 0; i < s.cards.size(); i++) {
                    CardInst c = s.cards.get(i);
                    if (!Isotope.isGw(c) || !Promotion.isPromoted(c) || !Cards.operational(an, i)) continue;
                    CardStats st = Cards.stats(c);
                    int base = st.thrust == null ? 0 : st.thrust.t;
                    if (best == null || base > best.base()) best = new Tw(q.idx, k, i, base, st.name);
                }
            }
        }
        return best;
    }

    /** The player's augmented Colonists at the Space (candidate passengers). */
    static List<Colonists.Held> candidates(Player q, String node) {
        List<Colonists.Held> out = new ArrayList<>();
        for (Colonists.Held h : Augmentations.colonistsAt(q, node)) if (Augmentations.augmented(h.card())) out.add(h);
        return out;
    }

    /** Has anyone completed an Exodus contract (4B1c)? */
    public static boolean exodusDone(GameState g) {
        for (Player p : g.players) if (Contracts.hasExodusEnterprise(p)) return true;
        return false;
    }

    /** One requirement line of the launch (4D3a) for the checklist. */
    public record Req(String text, boolean ok) {}

    public static List<Req> requirements(GameState g, Player p) {
        List<Req> out = new ArrayList<>();
        IsobankState b = g.isobank;
        boolean bernal = b != null && "bernal".equals(b.kind) && b.node != null;
        out.add(new Req("The isobank is an Anchored Bernal" + (b == null ? " (no isobank yet)" : ""), bernal));
        out.add(new Req("You have an augmented Colonist at the isobank", bernal && !candidates(p, b.node).isEmpty()));
        Tw tw = bernal ? bestTw(g, b.node) : null;
        out.add(new Req("An Operational TW thruster with its supports (no afterburn) is at the isobank" + (tw != null ? ": " + tw.name() + " of " + g.players.get(tw.pi()).name + " (base thrust " + tw.base() + ")" : ""), tw != null));
        boolean waived = g.anarchy || g.war != null;
        out.add(new Req("An Exodus contract has been completed by someone" + (waived ? " (not needed in War or Anarchy)" : ""), waived || exodusDone(g)));
        int total = Isobank.isototal(g), min = desperationMin(g);
        out.add(new Req("The isototal " + total + " is at least the desperation minimum " + min + " for " + g.players.size() + " player" + (g.players.size() == 1 ? "" : "s") + " (4E3)", total >= min));
        out.add(new Req("No starship has launched yet", g.starship == null));
        return out;
    }

    /* ---------------------------------------------------------------------------------------------- launch */

    /** The desperation launch (4D3, free action): the requirements hold, then the players with augmented Colonists at the isobank choose passengers in turn order. */
    public static void launch(GameState g) {
        Actions.requireFree(g);
        check(enabled(g), "The starship is a rule of Modules 1 and 2 played with Module 4 (4D3).");
        Player p = g.players.get(g.current);
        for (Req r : requirements(g, p)) check(r.ok(), "Cannot launch: " + r.text() + ".");
        Dice.log(g, p.name + " starts a desperation starshot from the isobank: the players with augmented Colonists there may send one as a passenger (4D3b).", p.idx, "event");
        Pending pd = new Pending();
        pd.type = "starshipPassenger";
        pd.initiator = p.idx;
        pd.queue = new ArrayList<>(StateOps.order(g));
        pd.cards = new ArrayList<>();
        pd.stacks = new ArrayList<>();
        g.pending = pd;
        advance(g, pd);
    }

    /** Move the passenger choice on to the next player who has an augmented Colonist there; when none is left the launch is completed. */
    private static void advance(GameState g, Pending pd) {
        String node = g.isobank.node;
        while (!pd.queue.isEmpty()) {
            Player q = g.players.get(pd.queue.get(0));
            List<String> uids = new ArrayList<>();
            for (Colonists.Held h : candidates(q, node)) uids.add(String.valueOf(h.card().uid));
            if (!uids.isEmpty()) { pd.stacks = uids; return; }
            pd.queue.remove(0);
        }
        g.pending = null;
        complete(g, pd);
    }

    /** A passenger choice: the Colonist (uid) joins the starship stack, or none (null). */
    public static void resolvePassenger(GameState g, String uid) {
        Pending pd = g.pending;
        check(pd != null && "starshipPassenger".equals(pd.type), "No passenger choice pending.");
        int pi = pd.queue.get(0);
        check(uid == null || uid.isBlank() || pd.stacks.contains(uid), "Choose one of your augmented Colonists at the isobank, or none.");
        if (uid != null && !uid.isBlank()) pd.cards.add(pi + ":" + uid);
        pd.queue.remove(0);
        advance(g, pd);
    }

    private static void complete(GameState g, Pending pd) {
        if (pd.cards.isEmpty()) {
            Dice.log(g, "No passenger joined: the starship does not launch (4D3b).", null, "system");
            return;
        }
        IsobankState b = g.isobank;
        StarshipState st = new StarshipState();
        st.node = b.node;
        List<Integer> order = new ArrayList<>(StateOps.order(g));
        List<CardInst> aboard = new ArrayList<>();
        for (String c : pd.cards) {
            String[] x = c.split(":");
            int pi = Integer.parseInt(x[0]), uid = Integer.parseInt(x[1]);
            Player q = g.players.get(pi);
            Colonists.Held h = Colonists.find(q, uid);
            if (h == null) continue;
            aboard.add(q.stacks.get(h.key()).cards.remove(h.idx()));
            StateOps.syncFuelDry(q, h.key());
            st.passengers.add(pi);
            st.uids.add(uid);
        }
        // the commander: the most Isotopes in their isovault, the isobanker breaks ties (4D3b)
        int best = -1;
        for (int pi : st.passengers) best = Math.max(best, Isobank.vault(g, pi));
        Integer cmd = null;
        for (int pi : st.passengers) if (Isobank.vault(g, pi) == best && (cmd == null || b.banker != null && pi == b.banker && cmd != b.banker)) { if (cmd == null || pi == b.banker) cmd = pi; }
        st.commander = cmd;
        Tw tw = bestTw(g, b.node);
        st.propulsion = tw == null ? null : tw.pi();
        if (tw != null) st.twUid = g.players.get(tw.pi()).stacks.get(tw.key()).cards.get(tw.idx()).uid;
        g.starship = st;
        Player c = g.players.get(cmd);
        Stack s = Stack.at(b.node);
        s.cards.addAll(aboard);
        c.stacks.starship = s;
        for (Player q : g.players) StateOps.cleanupStacks(g, q);
        Dice.log(g, "THE STARSHIP LAUNCHES from the isobank! " + c.name + " is the commander (command medallion, 4 VP); " + (tw == null ? "" : g.players.get(tw.pi()).name + "'s " + tw.name() + " (base thrust " + tw.base() + ") earns the propulsion medallion (4 VP). ") +
                "Passengers: " + String.join(", ", st.passengers.stream().map(i -> g.players.get(i).name).toList()) + ".", null, "event");
        if (g.contracts != null) g.contracts.exodusOpen = false; // 4D3c: moving away from the Bernal token deactivates the Exodus deck
        if (!g.anarchy) Dice.log(g, "EXODUS ANARCHY: launching the starship causes Anarchy until it exits the map (4D3e).", null, "event");
        g.anarchy = true;
        if (g.seniority > 1) Dice.log(g, "Exodus endgame: all but one Seniority Disk are removed (4D3c).", null, "system");
        g.seniority = Math.min(g.seniority, 1);
        st.endYear = g.year + 9;
        Dice.log(g, "The last Seniority Disk goes on the Sunspot Cycle 9 years ahead: the game ends when the Sunspot Cube moves beyond year " + st.endYear + " (4D3c).", null, "system");
    }

    /* ---------------------------------------------------------------------------------------------- flying */

    /**
     * Begin the starship's move on the commander's Turn (4D3c-d): net thrust 1, or 2 with the afterburn, which spends 1 Isotope of the commander's isovault (it is lost, 4E3a) and
     * gives no cooling; 3 Bonus Pivots; no Fuel Strip.
     */
    public static void start(GameState g, boolean afterburn) {
        check(g.move == null, "Already moving.");
        check(g.pending == null, "Resolve the pending decision first.");
        check(g.gameOver == null, "The game is over.");
        StarshipState st = g.starship;
        check(st != null && "flying".equals(st.phase), "No starship is flying.");
        Player p = g.players.get(g.current);
        check(st.commander != null && st.commander == p.idx, "Only the commander flies the starship, on their Turn (4D3b).");
        check(!StateOps.hasMoved(g, KEY), "The starship already moved this Turn (H1b).");
        Stack s = p.stacks.starship;
        check(s != null, "The starship Stack is gone.");
        if (afterburn) {
            check(Isobank.vault(g, p.idx) >= 1, "The afterburn expends 1 Isotope of your isovault.");
            g.isobank.vaults[p.idx]--;
            Dice.log(g, p.name + " afterburns: 1 Isotope of their isovault is expended (isototal " + Isobank.isototal(g) + ").", p.idx, null);
        }
        com.hf4all.game.model.MoveState m = new com.hf4all.game.model.MoveState();
        m.craft = KEY;
        m.name = "Starship";
        m.net = afterburn ? 2 : 1;
        m.base = 1;
        m.fuelCons = 0;
        m.gradeOk = true;
        m.burnLimit = com.hf4all.planner.rules.MoveRules.burnLimit(m.net);
        m.bonusPivots = 3;
        m.fuelAvail = 0;
        m.node = s.node;
        m.start = s.node;
        m.path.add(s.node);
        m.afterburn = afterburn;
        g.move = m;
        Dice.log(g, p.name + " flies the starship from " + GameData.get().map.name(s.node) + ": net thrust " + m.net + ", " + m.burnLimit + " burn" + (m.burnLimit == 1 ? "" : "s") + ", 3 Bonus Pivots, no Fuel (4D3d).", p.idx, null);
        g.diceLocked = false;
    }

    /**
     * Cargo transfer into the starship once it is underway (4D3d), a free action: from a stack of the current player Colocated with the starship, Isotopes
     * ({@code isoFts}) go to the giver's isovault (and so into the isototal), and an augmented Colonist ({@code cardIdx}, an index into that stack) joins the
     * passengers - at most one Colonist per player. Nothing else can be loaded.
     */
    public static void load(GameState g, String from, Integer cardIdx, int isoFts) {
        Actions.requireFree(g);
        check(onMap(g), "No starship is on the map (4D3d).");
        StarshipState st = g.starship;
        Player p = g.players.get(g.current);
        check(StateOps.STACKS.contains(from) && p.stacks.get(from) != null, "No such stack.");
        Stack src = p.stacks.get(from);
        check(st.node.equals(StateOps.stackNode(p, from)), "The stack must be Colocated with the starship for cargo transfer (4D3d).");
        check(cardIdx != null || isoFts > 0, "Nothing selected to load.");
        check(isoFts >= 0 && isoFts <= StateOps.stackIsoFts(p, from), "Not enough Isotopes in that stack.");
        Stack ship = st.commander == null ? null : g.players.get(st.commander).stacks.starship;
        check(ship != null, "The starship has no Stack.");
        CardInst colonist = null;
        if (cardIdx != null) {
            check(cardIdx >= 0 && cardIdx < src.cards.size(), "No such card.");
            colonist = src.cards.get(cardIdx);
            check(Colonists.isColonist(colonist) && Augmentations.augmented(colonist), "Only an augmented Colonist can be loaded onto the starship (4D3d).");
            check(!st.passengers.contains(p.idx), "Each player may have only one Colonist aboard (4D3b).");
        }
        if (isoFts > 0) {
            StateOps.addIsoFts(p, from, -isoFts);
            g.isobank.vaults[p.idx] += isoFts;
            Dice.log(g, p.name + " loads " + Fmt.plural(isoFts, "Isotope") + " onto the starship: they go to their isovault (isototal " + Isobank.isototal(g) + ", 4D3d).", p.idx, "good");
        }
        if (colonist != null) {
            src.cards.remove(colonist);
            ship.cards.add(colonist);
            st.passengers.add(p.idx);
            st.uids.add(colonist.uid);
            Dice.log(g, p.name + " loads the augmented Colonist " + Cards.stats(colonist).name + " onto the starship (4D3d).", p.idx, "good");
        }
        StateOps.syncFuelDry(p, from);
        StateOps.cleanupStacks(g, p);
    }

    /** A Hazard Roll of the starship: unless some player pays 1 Isotope at their Bank / LEO (to the speculator), the die decides (4D3f). Returns true when the starship was lost. */
    static boolean hazard(GameState g, boolean pay, Integer payer, String label) {
        Player p = g.players.get(g.current);
        if (pay) {
            Player q = g.players.get(payer == null ? p.idx : payer);
            check(Isobank.bank(q) >= 1, q.name + " has no Isotope at their Bank to pay for the Hazard (4D3f).");
            Isobank.addBank(q, -1);
            g.isobank.speculator++;
            Dice.log(g, q.name + " pays 1 Isotope at their Bank so the starship makes no Hazard Roll (" + label + ").", q.idx, "good");
            return false;
        }
        return Actions.hazardRoll(g, p.idx, KEY, false, label).lost();
    }

    /** After a step or the end of the move: does the starship stand where an Ad Astra exit leaves the map (4D3g)? Returns true when the move is over (exited). */
    static boolean checkExit(GameState g) {
        StarshipState st = g.starship;
        if (st == null || !"flying".equals(st.phase) || g.move == null) return false;
        Player p = g.players.get(g.current);
        Stack s = p.stacks.starship;
        if (s == null) return false;
        st.node = s.node;
        Rules.Exit exit = null;
        for (Rules.Exit e : GameData.get().rules.exits) if (e.anchor().equals(s.node)) exit = e;
        if (exit == null) return false;
        int total = Isobank.isototal(g), min = desperationMin(g);
        if (total < min) {
            Dice.log(g, "The starship reaches the " + exit.name() + " but the isototal " + total + " is below the desperation minimum " + min + ": it cannot exit (4D3a).", p.idx, "bad");
            return false;
        }
        StateOps.markMoved(g, KEY);
        g.move = null;
        if ("jupiter".equals(exit.id())) { // 4D3g: to the solar oberth, two Turns, then the exit
            s.node = OBERTH;
            st.node = OBERTH;
            st.phase = "oberth";
            st.oberthTurns = 2;
            Dice.log(g, "The starship takes the Jupiter-Sol-Jupiter exit and waits at the solar oberth for two Turns (4D3g).", p.idx, "event");
        } else exited(g, exit.id());
        return true;
    }

    private static void exited(GameState g, String exit) {
        StarshipState st = g.starship;
        st.phase = "exited";
        st.exit = exit;
        st.oberthTurns = null;
        Dice.log(g, "THE STARSHIP EXITS THE SOLAR SYSTEM (" + exit + "): its cards and Isotopes are frozen (4D3g). Exodus Anarchy ends.", null, "event");
        g.anarchy = false;
        if (g.contracts != null) g.contracts.exodusOpen = true; // the starship token is off the map: the Exodus deck is active again
        if (Operations.solitaire(g)) { // 4G4: a solitaire player wins by exiting with a Max isototal, by how soon
            int total = Isobank.isototal(g);
            int cycle = (g.year - 1) / 12 + 1;
            if (level(g, total) >= 3 && cycle <= 7) {
                st.victory = cycle <= 5 ? "Polynesian" : cycle <= 6 ? "Columbus" : "Viking";
                Dice.log(g, "VICTORY (4G4): the starship exits the map with a Max isototal (" + total + ") in cycle " + cycle + " - " + victoryName(st.victory) + "!", null, "good");
                Events.finish(g);
                return;
            }
            Dice.log(g, "The exit is no victory (4G4): " + (level(g, total) < 3 ? "the isototal " + total + " is not Max." : "it took more than 7 cycles."), null, "bad");
        }
        if ("jupiter".equals(exit)) { // the game ends at the next seniority threshold (4D3c)
            int toThreshold = 11 - g.cyclePos;
            st.endYear = Math.min(st.endYear == null ? Integer.MAX_VALUE : st.endYear, g.year + toThreshold);
        }
    }

    static String victoryName(String level) {
        return switch (level) { case "Polynesian" -> "Polynesian (decisive victory, 5 cycles)"; case "Columbus" -> "Columbus (victory, 6 cycles)"; default -> "Viking (marginal victory, 7 cycles)"; };
    }

    /** The verdict of a solitaire game with the isobank (4G4); null in any other game. */
    static String solitaireResult(GameState g) {
        if (!Operations.solitaire(g) || !enabled(g)) return null;
        if (g.starship != null && g.starship.victory != null) return "Victory: " + victoryName(g.starship.victory);
        return "No victory: you did not exit the map with a Max desperation starship (4G4).";
    }

    /** End of a Turn: at the solar oberth the commander's Turns count down, then the starship exits (4D3g). */
    static void turnEnded(GameState g, Player p) {
        StarshipState st = g.starship;
        if (st == null || !"oberth".equals(st.phase) || st.commander == null || st.commander != p.idx) return;
        st.oberthTurns = (st.oberthTurns == null ? 1 : st.oberthTurns) - 1;
        if (st.oberthTurns <= 0) exited(g, "jupiter");
        else Dice.log(g, "The starship stays at the solar oberth: " + st.oberthTurns + " Turn left (4D3g).", null, null);
    }

    /** The game-end check at the year end (4D3c): has the Sunspot Cube moved beyond the Seniority Disk of the Exodus endgame? */
    static boolean endsNow(GameState g) { return g.starship != null && g.starship.endYear != null && g.year >= g.starship.endYear; }

    /* ---------------------------------------------------------------------------------------------- mutiny (4D3h) */

    /** The game ends with the starship not exited: the commander gets the default chit and is dishonored - the medallions go to the next passenger with the most Isotopes, or are discarded. */
    static void mutiny(GameState g) {
        StarshipState st = g.starship;
        if (st == null || "exited".equals(st.phase) || st.commander == null || Boolean.TRUE.equals(st.dishonored)) return;
        int old = st.commander;
        Dice.log(g, "MUTINY: the starship has not exited by the end of the game: " + g.players.get(old).name + " takes the default chit and is dishonored (4D3h).", old, "bad");
        Contracts.claimChit(g, old, "M4N253", "r");
        Integer next = null;
        int best = -1;
        for (int pi : st.passengers) if (pi != old && Isobank.vault(g, pi) > best) { best = Isobank.vault(g, pi); next = pi; }
        st.dishonored = true;
        IsobankState b = g.isobank;
        boolean wasBanker = b != null && b.banker != null && b.banker == old;
        st.commander = next;
        if (wasBanker) b.banker = next;
        Dice.log(g, next == null ? "There are no other passengers: the medallions are discarded." : g.players.get(next).name + " gets the command medallion" + (wasBanker ? " and the isobanker medallion" : "") + " (4D3h).", next, null);
    }

    /* ---------------------------------------------------------------------------------------------- scoring (4E2f, 4E3, 4E4) */

    /** Does an endgame starshot occur without a launch (4E2f): a Bernal isobank with the Reckless isototal and an Operational TW thruster at it? */
    static boolean endgameStarshot(GameState g) {
        IsobankState b = g.isobank;
        return b != null && "bernal".equals(b.kind) && b.node != null && level(g, Isobank.isototal(g)) >= 1 && bestTw(g, b.node) != null;
    }

    /** The Project Exodus VP of a player: {rank, medals, augmentations}, or null when no starshot scores (4E2f). */
    public static int[] score(GameState g, int pi) {
        if (!enabled(g) || g.isobank == null) return null;
        StarshipState st = g.starship;
        boolean exited = st != null && "exited".equals(st.phase);
        boolean full = exited || st == null && endgameStarshot(g);
        if (st != null && !exited) return new int[] {0, medals(g, pi), 0}; // launched, not exited: only the medallions
        if (!full) return null;
        int total = Isobank.isototal(g), lvl = level(g, total);
        if (lvl == 0) return null;
        int rank = rankVp(g, pi, lvl);
        int aug = 0;
        Player p = g.players.get(pi);
        if (exited) {
            Stack s = null;
            for (Player q : g.players) if (q.stacks.starship != null) s = q.stacks.starship;
            if (s != null) for (int i = 0; i < st.uids.size(); i++) if (st.passengers.get(i) == pi) for (CardInst c : s.cards) if (c.uid != null && c.uid.equals(st.uids.get(i))) aug += Augmentations.of(c).size();
        } else for (Colonists.Held h : Colonists.inPlay(p)) aug = Math.max(aug, Augmentations.of(h.card()).size()); // any one Colonist of yours (4E4d)
        return new int[] {rank, medals(g, pi), aug};
    }

    /** The medallions (4 VP each) the player holds in a starshot: command (most Isotopes in the isovaults, not dishonored) and propulsion (highest base thrust TW thruster). */
    static int medals(GameState g, int pi) {
        int n = 0;
        StarshipState st = g.starship;
        Integer cmd = st != null ? st.commander : commanderNoLaunch(g);
        Integer prop = st != null ? st.propulsion : propulsionNoLaunch(g);
        if (cmd != null && cmd == pi) n += 4;
        if (prop != null && prop == pi) n += 4;
        return n;
    }

    private static Integer commanderNoLaunch(GameState g) {
        int best = 0;
        Integer who = null;
        for (int pi : StateOps.order(g)) {
            int c = Isobank.contribution(g, g.players.get(pi));
            if (c > best || c == best && who != null && g.isobank != null && g.isobank.banker != null && pi == g.isobank.banker) { best = c; who = pi; }
        }
        return who;
    }

    private static Integer propulsionNoLaunch(GameState g) {
        Tw tw = g.isobank != null && g.isobank.node != null ? bestTw(g, g.isobank.node) : null;
        return tw == null ? null : tw.pi();
    }

    /** Rank VP (4E4b) by the Isotopes in each isovault (with the Ad Astra bonus): ties split the VP of the places they share, rounding down. */
    static int rankVp(GameState g, int pi, int lvl) {
        int[] vp = RANK_VP[lvl];
        List<Integer> order = new ArrayList<>();
        for (Player p : g.players) order.add(p.idx);
        order.sort((a, b) -> Isobank.contribution(g, g.players.get(b)) - Isobank.contribution(g, g.players.get(a)));
        int pos = 0;
        while (pos < order.size()) {
            int c = Isobank.contribution(g, g.players.get(order.get(pos)));
            int end = pos;
            while (end < order.size() && Isobank.contribution(g, g.players.get(order.get(end))) == c) end++;
            if (order.subList(pos, end).contains(pi)) {
                int sum = 0;
                for (int k = pos; k < end; k++) sum += k < 3 ? vp[k] : 0;
                return sum / (end - pos);
            }
            pos = end;
        }
        return 0;
    }

    /* ---------------------------------------------------------------------------------------------- view */

    public record View(boolean launched, String phase, Integer commander, Integer propulsion, List<Integer> passengers, String node, String name, Integer endYear, Integer oberthTurns, String exit,
                       List<Req> reqs, int min, int crisis, int max, int isototal, int level, String levelName, boolean canLaunch, Boolean dishonored) {}

    public static View view(GameState g) {
        if (!enabled(g) || g.isobank == null) return null;
        Player p = g.players.get(g.current);
        StarshipState st = g.starship;
        List<Req> reqs = st == null ? requirements(g, p) : List.of();
        int total = Isobank.isototal(g);
        boolean can = st == null && g.pending == null && g.move == null && reqs.stream().allMatch(Req::ok);
        String node = st != null ? st.node : g.isobank.node;
        return new View(st != null, st == null ? null : st.phase, st == null ? null : st.commander, st == null ? null : st.propulsion, st == null ? List.of() : st.passengers, node,
                node == null ? null : GameData.get().map.name(node), st == null ? null : st.endYear, st == null ? null : st.oberthTurns, st == null ? null : st.exit, reqs, desperationMin(g), CRISIS[Math.min(Math.max(g.players.size(), 1), 6) - 1], MAX[Math.min(Math.max(g.players.size(), 1), 6) - 1], total, level(g, total), levelName(level(g, total)), can,
                st == null ? null : st.dishonored);
    }
}
