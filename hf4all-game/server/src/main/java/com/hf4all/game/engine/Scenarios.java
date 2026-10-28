package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Demo scenarios for testing the game's flows by hand: each is the demo position
 * (DemoFactory: Amelia, Bo - the 1st Player - and Clara) changed so that one
 * decision of the game is one click away. Where dice decide, the RNG is set so the
 * next rolls are known (a "loaded die", said in the text). Every scenario has a
 * check that its decision really is reachable (ScenariosTest).
 */
public final class Scenarios {

    private Scenarios() {}

    /** What the title screen lists: id, group, title and what to do. */
    public record Info(String id, String group, String title, String text) {}

    private record Def(Info info, Supplier<GameState> build, Consumer<GameState> check) {}

    private static final String LEO = "90";
    private static final String LEO_AEROBRAKE = "956";  // aerobrake Hazard next to LEO
    private static final String LEO_BURN = "91";        // the cycler burn between LEO and the Van Allen belts (flare-shielded)
    private static final String FLYBY = "44";           // Earth-zone flyby next to the aerobrake below
    private static final String AEROBRAKE = "98";       // aerobrake Hazard entered from that flyby
    private static final String OPEN_SPACE = "18";      // an Earth-zone Hohmann, unshielded against flares
    private static final String UNITAS = "364";         // size 4 Site whose exit is no lander burn
    private static final String VENUS_AEROSTAT = "35";  // Venus Aerostat-Xity: Atmospheric, size 11, a Push Site
    private static final String VENUS_LANDER = "1484";  // the first of the 3 lander burns above it (then 1483, 1482)
    private static final String LVO = "1481";           // Low Venus Orbit, above the lander burns
    private static final String PSYCHE = "377";         // size 5 Site; its only exit is a crash Hazard, no lander burn
    private static final String PSYCHE_EXIT = "376";
    private static final String VAN_ALLEN = "92";       // radiation belt
    private static final String PHOBOS = "260";         // Bo's Factory (C)
    private static final String NEREUS = "333";         // Amelia's Claim (V)
    private static final String LUNA = "115";           // Clara's Factory + Colony (S, size 9)
    private static final String ARISTARCHUS = "114";    // Luna: Aristarchus plateau (H, size 9)
    private static final String VESTA = "365";          // Clara's glitched Outpost
    private static final String CERES = "353";
    private static final String CERES_L = "354";        // Lagrange Space next to Ceres, Minerva and Aegis
    private static final String MINERVA = "349";        // size 3, next to the Lagrange Space by Ceres
    private static final String AEGIS = "350";          // size 1, next to the Lagrange Space by Ceres
    private static final String KREUTZ = "619";
    private static final int AMELIA = 0, BO = 1, CLARA = 2;

    private static final List<Def> DEFS = new ArrayList<>();

    private static void add(String id, String group, String title, String text, Supplier<GameState> build, Consumer<GameState> check) {
        DEFS.add(new Def(new Info(id, group, title, text), build, check));
    }

    static {
        add("classic", "Start", "Mid-game demo",
                "The demo position: year 9, Amelia (NASA) to play, Bo is the 1st Player. Nothing staged.",
                DemoFactory::build, g -> {});

        /* ---------------------------------------------------------- Operations (I) */
        add("op-income", "Operations", "Income (I1)",
                "Amelia's Operation: Income - the Aquas from her Claims and Factories.",
                DemoFactory::build, g -> need(g.turn.op == null, "operation free"));
        add("op-auction", "Operations", "Research auction and a tie (I2)",
                "Patents tab ▸ Auction. Everyone has 6 Aquas: bid the same as another player and, as the initiator, pick the winner (I2e).",
                () -> { GameState g = DemoFactory.build(); for (Player p : g.players) p.aquas = 6; return g; },
                g -> need(g.players.stream().filter(p -> Operations.canBid(g, p.idx)).count() >= 2, "two bidders"));
        add("op-free-market", "Operations", "Free Market: sell (I3)",
                "Sell a Hand card for 3 Aquas, or the Black-Side Femtochemistry in Amelia's LEO stack at the D stock price.",
                () -> { GameState g = DemoFactory.build(); pl(g, AMELIA).stacks.leo.cards.add(card(g, "CF076", "b")); return g; },
                g -> need(Operations.blackSalePrice(g, last(pl(g, AMELIA).stacks.leo)) != null && !pl(g, AMELIA).hand.isEmpty(), "something to sell"));
        add("op-boost", "Operations", "Boost with a radiator (I4)",
                "Boost Hand cards to LEO: Salt-cooled Reflux Tube is a radiator - choose its orientation. Launch Fees: Amelia gets an Aqua for any boost.",
                () -> { GameState g = DemoFactory.build(); pl(g, AMELIA).aquas = 14; return g; },
                g -> need(pl(g, AMELIA).hand.contains("CD096"), "radiator in hand"));
        add("op-refuel", "Operations", "Site refuel: ISRU or an opponent's Factory (I5)",
                "Amelia's Rocket is on Phobos, Bo's Factory. Site Refuel: ISRU with the Sandworm, or Bo's Factory - tick “Bo gives permission” (no Hijack: Amelia is not Felonious).",
                () -> {
                    GameState g = DemoFactory.build();
                    rocket(g, AMELIA, PHOBOS, 3, card(g, "CB059", "b"));
                    return g;
                },
                g -> {
                    List<Operations.RefuelOpt> o = Operations.refuelOptions(g);
                    need(o.stream().anyMatch(x -> x.kind.equals("isru")) && o.stream().anyMatch(x -> x.kind.equals("factory") && x.owner != null && x.owner == BO), "ISRU + Bo's Factory");
                });
        add("op-refuel-air", "Operations", "Air-Eater refuel and FINAO (I5c)",
                "Amelia's Rocket sits in the aerobrake next to LEO with an Air-Eater. Site Refuel: Hazard Roll or pay FINAO.",
                () -> {
                    GameState g = DemoFactory.build();
                    rocket(g, AMELIA, LEO_AEROBRAKE, 4, card(g, "CG115", "b"), card(g, "CT045", "b"));
                    return g;
                },
                g -> need(Operations.refuelOptions(g).stream().anyMatch(x -> x.kind.equals("airEater")), "air-eater option"));
        add("op-prospect", "Operations", "Prospect with a raygun (I6)",
                "Amelia's Rocket is at the Lagrange point by Ceres with a Lorentz-Propelled Microprobe (raygun, Nanites re-roll): prospect several Sites at once and choose which failure to re-roll.",
                () -> {
                    GameState g = DemoFactory.build();
                    rocket(g, AMELIA, CERES_L, 3, card(g, "CB067", "b"));
                    return g;
                },
                g -> need(Operations.prospectOptions(g).stream().anyMatch(o -> o.raygun && o.targets.size() >= 2 && Boolean.TRUE.equals(o.reroll)), "raygun with 2+ Sites"));
        add("op-prospect-luna", "Operations", "Prospect Luna: the 1st Player's permission (I6.1)",
                "Amelia's Rocket has landed on Luna (Shackleton, unclaimed here) with a Sandworm buggy. Prospect: tick “Bo gives permission” - Bo is the 1st Player.",
                () -> {
                    GameState g = DemoFactory.build();
                    Site s = StateOps.site(g, LUNA);
                    s.claim = null;
                    s.factory = false;
                    s.colony = false;
                    rocket(g, AMELIA, LUNA, 3, card(g, "CB059", "b"));
                    return g;
                },
                g -> need(g.firstPlayer != g.current && Operations.prospectOptions(g).stream().anyMatch(o -> o.targets.contains(LUNA)), "Luna target"));
        add("op-industrialize", "Operations", "Industrialize (I7)",
                "Amelia's Rocket is on her Claim on Nereus with two robonauts and two refineries: choose which pair builds the Factory (they are decommissioned).",
                () -> {
                    GameState g = DemoFactory.build();
                    rocket(g, AMELIA, NEREUS, 3, card(g, "CB059", "b"), card(g, "CB062", "b"), card(g, "CF070", "w"), card(g, "CF073", "b"));
                    return g;
                },
                g -> need(Operations.industrializeOptions(g).stream().anyMatch(o -> o.robos.size() >= 2 && o.refs.size() >= 2), "2 robonauts + 2 refineries"));
        add("op-et", "Operations", "ET production: own or an opponent's Factory (I8)",
                "Amelia has a Factory on Nereus (V). ET Production: Ablative Plate there, or Salt-cooled Reflux Tube (C) at Bo's Phobos Factory with his permission - and a radiator orientation.",
                () -> {
                    GameState g = DemoFactory.build();
                    StateOps.site(g, NEREUS).factory = true;
                    return g;
                },
                g -> {
                    List<Operations.EtOpt> o = Operations.etOptions(g);
                    need(o.stream().anyMatch(x -> x.owner == null && !x.cards.isEmpty()) && o.stream().anyMatch(x -> x.owner != null && !x.cards.isEmpty()), "own + opponent Factory");
                });
        add("op-delivery", "Operations", "Delivery (I9)",
                "Amelia's Outpost at her Nereus Factory holds a Black-Side card and FTs: deliver it to LEO.",
                () -> {
                    GameState g = DemoFactory.build();
                    StateOps.site(g, NEREUS).factory = true;
                    Stack o = Stack.at(NEREUS);
                    o.cards.add(card(g, "CF076", "b"));
                    o.fts = 6;
                    pl(g, AMELIA).stacks.out1 = o;
                    return g;
                },
                g -> need(Operations.deliveryOptions(g).stream().anyMatch(o -> o.affordable), "affordable delivery"));
        add("op-mine-revival", "Operations", "Mine Revival: a card Operation (Termite Nest)",
                "Amelia's Rocket stands on busted Unitas (size 4) with a Termite Nest powered by Ultracold Neutrons. The Mine Revival Operation removes the busted disk and places her Claim.",
                () -> {
                    GameState g = DemoFactory.build();
                    Site s = StateOps.site(g, UNITAS);
                    s.claim = null;
                    s.factory = false;
                    s.colony = false;
                    s.busted = true;
                    rocket(g, AMELIA, UNITAS, 3, card(g, "CF078", "b"), card(g, "CX083", "b"));
                    return g;
                },
                g -> need(!Operations.mineRevivalOptions(g).isEmpty(), "Mine Revival option"));
        add("op-jellybots", "Operations", "Industrialize as a free action (Solid Flame JELLYBOTS)",
                "Amelia's Rocket is on her Claim on Nereus with a Nanobot, a Solid Flame refinery (JELLYBOTS) and Ultracold Neutrons: industrializing there is a free action (Free actions ▸ Industrialize (Jellybots)), so the Operation stays unused.",
                () -> {
                    GameState g = DemoFactory.build();
                    rocket(g, AMELIA, NEREUS, 3, card(g, "CB062", "b"), card(g, "CF079", "b"), card(g, "CX083", "b"));
                    return g;
                },
                g -> need(Operations.industrializeOptions(g).stream().anyMatch(o -> Boolean.TRUE.equals(o.free)), "free industrialization"));

        add("m1-promote", "Operations", "Module 1: Promotion (1A5)",
                "A Module 1 game. Amelia's Rocket stands at her own Colony on Luna: Aristarchus plateau (an H Site) with the VISTA GW thruster (dome H), and her Outpost 1 at Clara's Colony on Luna: Shackleton (an S Site) with the Poodle Steam Freighter (dome S). Promotion: flip a card to its Purple-Side - Clara's Colony needs her permission.",
                () -> {
                    GameState g = DemoFactory.build();
                    module1(g);
                    Site own = StateOps.site(g, ARISTARCHUS);
                    own.claim = AMELIA;
                    own.factory = true;
                    own.colony = true;
                    own.visited = new ArrayList<>(List.of(AMELIA));
                    rocket(g, AMELIA, ARISTARCHUS, 3, card(g, "M1W159", "b"));
                    Stack outpost = Stack.at(LUNA);
                    outpost.cards.add(card(g, "M1F166", "b"));
                    pl(g, AMELIA).stacks.out1 = outpost;
                    return g;
                },
                g -> {
                    List<Promotion.Opt> o = Promotion.options(g);
                    need(o.size() == 2 && o.stream().anyMatch(x -> x.owner == null && x.why.equals("H Spectral Colony"))
                            && o.stream().anyMatch(x -> x.owner != null && x.owner == CLARA && x.why.equals("S Spectral Colony")), "an own and an opponent's promotion Colony");
                });

        add("m1-gw", "Operations", "Module 1: GW thruster, isotope fuel and afterburn (1C)",
                "A Module 1 game; Amelia's iso-standard is H (Helium-3, from her VISTA GW thruster). Her Rocket stands on her Factory on Luna: Aristarchus plateau (an H Site) with 2 steps of gold Fuel and 1 gold FT; Outpost 1 holds 3 more gold FTs. Site Refuel ▸ Isotope factory refuel (1 gold FT, not 7 water); Free actions ▸ Load fuel ▸ gold FTs (water would mix the Fuel down, F4d); Move ▸ the VISTA GW with afterburn: +3 net thrust for one step of gold Fuel.",
                () -> {
                    GameState g = DemoFactory.build();
                    module1(g);
                    Site own = StateOps.site(g, ARISTARCHUS);
                    own.claim = AMELIA;
                    own.factory = true;
                    own.colony = true;
                    own.visited = new ArrayList<>(List.of(AMELIA));
                    rocket(g, AMELIA, ARISTARCHUS, 0, card(g, "M1W159", "b"), card(g, "CG111", "b"), card(g, "CD092", "w"));
                    Stack r = pl(g, AMELIA).stacks.rocket;
                    r.setIsoFts(1);
                    StateOps.syncRocketDry(pl(g, AMELIA));
                    FuelTrack.addFuel(r.fuel, 2, "isotope");
                    Stack outpost = Stack.at(ARISTARCHUS);
                    outpost.setIsoFts(3);
                    pl(g, AMELIA).stacks.out1 = outpost;
                    Isotope.sync(g, pl(g, AMELIA));
                    return g;
                },
                g -> {
                    Player a = pl(g, AMELIA);
                    need("H".equals(a.isoStd), "iso-standard H");
                    need(Operations.refuelOptions(g).stream().anyMatch(o -> "isotope".equals(o.grade) && o.fts == 1 && o.owner == null), "isotope factory refuel");
                    need(a.stacks.rocket.isoFtsOr0() == 1 && a.stacks.out1.isoFtsOr0() == 3 && "isotope".equals(a.stacks.rocket.fuel.grade), "gold FTs and gold Fuel");
                    Movement.Plan ab = Movement.plan(g, index(a.stacks.rocket, "M1W159"), true, null);
                    need(ab.ok && Integer.valueOf(3).equals(ab.afterburnGain), "GW afterburn +3");
                });

        add("m1-freighter", "Operations", "Module 1: the Freighter Stack (1B)",
                "A Module 1 game. Amelia stands on her own Factory on Nereus with a Poodle Steam Freighter card in her Hand and an Outpost there holding two cards and 3 FTs. ET production ▸ the Freighter card ▸ 'new Freighter Stack' (one click; Poodle Steam has Load-limit 2, Factory loading only). Then drag the Outpost's cards and FTs into the Freighter Stack on the playmat or in the dock: Mass 2 fits, a third unit does not (Load Limit, 1B3a). Clara's promoted Freighter Stack on Luna (the big cube on the map) carries 5 of its 6 Mass.",
                () -> {
                    GameState g = DemoFactory.build();
                    module1(g);
                    StateOps.site(g, NEREUS).factory = true;
                    Player a = pl(g, AMELIA);
                    a.hand.add("M1F166");
                    for (List<String> deck : g.decks.values()) deck.remove("M1F166");
                    Stack out = Stack.at(NEREUS);
                    out.cards.addAll(List.of(card(g, "CG104", "b"), card(g, "CB059", "b")));
                    out.fts = 3;
                    a.stacks.out1 = out;
                    // Clara: a promoted Fission GCR (Load-limit 6) with 5 Mass of Cargo, on her Luna Factory.
                    Stack fr = Stack.at(LUNA);
                    fr.cards.addAll(List.of(card(g, "M1F165", "p"), card(g, "CG111", "b"), card(g, "CX081", "b"), card(g, "CB065", "b")));
                    fr.fts = 2;
                    pl(g, CLARA).stacks.freighter = fr;
                    return g;
                },
                g -> {
                    Player a = pl(g, AMELIA), c = pl(g, CLARA);
                    need(a.stacks.freighter == null && a.hand.contains("M1F166"), "a Freighter card in the Hand");
                    need(Operations.etOptions(g).stream().anyMatch(o -> o.node.equals(NEREUS) && o.cards.stream().anyMatch(x -> x.cid.equals("M1F166"))), "ET production of the Freighter at Nereus");
                    need(c.stacks.freighter != null && FreighterStack.load(c.stacks.freighter) == 5 && FreighterStack.loadLimit(c.stacks.freighter.cards) == 6, "Clara's Freighter Stack near its Load-limit");
                    need(a.stacks.out1 != null && NEREUS.equals(a.stacks.out1.node), "cargo at the Factory");
                });

        /* ------------------------------------------------------------ Movement (H) */
        add("mv-engine", "Movement", "Engine builder: choose the supports (J1c)",
                "Amelia's Rocket has thrusters needing reactors and generators. Move ▸ Construct new engine: the Ablative Plate can fire with two different reactors.",
                () -> {
                    GameState g = DemoFactory.build();
                    rocket(g, AMELIA, LEO, 6, card(g, "CT052", "w"), card(g, "CX086", "w"), card(g, "CX091", "w"), card(g, "CG114", "b"),
                            card(g, "CT051", "w"), card(g, "CX090", "w"));
                    return g;
                },
                g -> {
                    int i = index(pl(g, AMELIA).stacks.rocket, "CT052");
                    Movement.Plan pl = Movement.plan(g, i, false, new Movement.PlanOpts());
                    need(pl.slots.stream().anyMatch(s -> s.options.size() >= 2), "a support choice");
                });
        add("mv-hazard", "Movement", "Aerobrake Hazard: FINAO or roll (H7)",
                "Amelia's Rocket coasts at a flyby next to an aerobrake. Move with the Crew into the aerobrake: pay FINAO or roll - loaded die: the roll is a 1 and the Rocket explodes.",
                () -> { GameState g = DemoFactory.build(); pl(g, AMELIA).stacks.rocket.node = FLYBY; rig(g, 1); return g; },
                g -> {
                    Movement.start(g, 0, false, null);
                    need(Movement.options(g).stream().anyMatch(o -> o.to.equals(AEROBRAKE) && o.legal && o.hazard != null), "hazard option");
                    Movement.step(g, AEROBRAKE, null);
                    need(g.booms != null && !g.booms.isEmpty(), "the Rocket is lost");
                });
        add("mv-belt", "Movement", "Radiation belt roll (H9)",
                "Move with Re Solar Moth (net 3) through the burn into the Van Allen belt. Loaded die: the Belt Roll is a 6 (+2 red season) - weak cards fry.",
                () -> { GameState g = DemoFactory.build(); rig(g, 6); return g; },
                g -> {
                    Movement.start(g, index(pl(g, AMELIA).stacks.rocket, "CT048"), false, null);
                    Movement.step(g, LEO_BURN, null);
                    Movement.step(g, VAN_ALLEN, null);
                    need(g.booms != null && !g.booms.isEmpty(), "cards lost in the belt");
                });
        add("mv-factory", "Movement", "Liftoff with an opponent's Factory (H6c, N5)",
                "Amelia's Rocket is on Unitas (size 4), where Clara has a Factory. Move with Re Solar Moth (net 1 out here): the liftoff needs Clara's Factory - tick her permission, then pay FINAO or take the Hazard Roll.",
                () -> {
                    GameState g = DemoFactory.build();
                    Site s = StateOps.site(g, UNITAS);
                    s.claim = CLARA;
                    s.factory = true;
                    pl(g, AMELIA).stacks.rocket.node = UNITAS;
                    return g;
                },
                g -> {
                    Movement.start(g, index(pl(g, AMELIA).stacks.rocket, "CT048"), false, null);
                    need(Movement.options(g).stream().anyMatch(o -> Boolean.TRUE.equals(o.factoryLiftoff) && o.factoryOwner != null && o.factoryOwner == CLARA), "factory liftoff");
                });
        add("mv-factory-liftoff", "Movement", "Factory-assisted liftoff from a high-gravity Site (H6c)",
                "Amelia's probe (a Pulsed Plasmoid, no Crew: net thrust far below Size 5) is on Psyche at her own Factory - no Colony, no Powersat. Move ▸ to the Space next to it: " +
                "the liftoff is factory-assisted, so a Hazard Roll (loaded die: a 4) or FINAO, and the crash Hazard of that first Space is ignored.",
                () -> {
                    GameState g = DemoFactory.build();
                    Site s = StateOps.site(g, PSYCHE);
                    s.claim = AMELIA;
                    s.factory = true;
                    s.colony = false;
                    s.busted = false;
                    probe(g, AMELIA, PSYCHE, 3, card(g, "CT047", "b"));
                    rig(g, 4);
                    return g;
                },
                g -> {
                    need(!StateOps.hasPowersat(g, pl(g, AMELIA)), "no Powersat");
                    Movement.start(g, index(pl(g, AMELIA).stacks.rocket, "CT047"), false, null);
                    need(g.move.net <= 5, "thrust below the Site's Size");
                    Movement.MoveOption o = option(g, PSYCHE_EXIT);
                    need(o.legal && Boolean.TRUE.equals(o.factoryLiftoff) && Boolean.TRUE.equals(o.hazardRoll) && o.hazard == null, "factory liftoff, its Hazard ignored");
                    Movement.step(g, PSYCHE_EXIT, null);
                    need(PSYCHE_EXIT.equals(pl(g, AMELIA).stacks.rocket.node), "lifted off");
                });
        add("mv-rocketplane", "Movement", "Acetylene rocketplane liftoff (H6c)",
                "Amelia's probe (a Pulsed Plasmoid, no Crew - far below Size 11) is on the Venus Aerostat-Xity, where she has a Push Factory (so no Hazard Roll for the factory-assist), " +
                "and Outpost 1 there holds 30 FTs. Move ▸ and click the lander burn above: the rocketplane burns 2 x the Wet Mass in FTs. Then cross the 3 lander burns " +
                "(the acid-cloud Hazard on the way: loaded die, a 4) to Low Venus Orbit - the rulebook example [H6c].",
                () -> {
                    GameState g = DemoFactory.build();
                    Site s = StateOps.site(g, VENUS_AEROSTAT);
                    s.claim = AMELIA;
                    s.factory = true;
                    s.colony = false;
                    s.busted = false;
                    probe(g, AMELIA, VENUS_AEROSTAT, 3, card(g, "CT047", "b"));
                    Stack o = Stack.at(VENUS_AEROSTAT);
                    o.fts = 30;
                    pl(g, AMELIA).stacks.out1 = o;
                    rig(g, 4);
                    return g;
                },
                g -> {
                    Movement.start(g, index(pl(g, AMELIA).stacks.rocket, "CT047"), false, null);
                    Movement.MoveOption o = option(g, VENUS_LANDER);
                    need(o.legal && o.rocketplane != null && !Boolean.TRUE.equals(o.hazardRoll), "rocketplane liftoff");
                    int fts = pl(g, AMELIA).stacks.out1.ftsOr0();
                    Movement.step(g, VENUS_LANDER, null);
                    Stack out1 = pl(g, AMELIA).stacks.out1;
                    need((out1 == null ? 0 : out1.ftsOr0()) == fts - o.rocketplane, "FTs spent");
                    for (String n : List.of("1483", "1482", LVO)) Movement.step(g, n, null);
                    need(LVO.equals(pl(g, AMELIA).stacks.rocket.node), "in Low Venus Orbit");
                });
        add("mv-push", "Movement", "Negotiated push from a Powersat (N4a)",
                "Clara has the Powersat privilege. Move: tick “Clara gives permission” and see Re Solar Moth's net thrust change.",
                DemoFactory::build,
                g -> {
                    Movement.PlanOpts push = new Movement.PlanOpts();
                    push.push = true;
                    need(StateOps.hasPowersat(g, pl(g, CLARA)) && Movement.plan(g, index(pl(g, AMELIA).stacks.rocket, "CT048"), false, push).ok, "push plan");
                });

        add("m1-elevator", "Operations", "Module 1: Epic Hazard and the Mars Space Elevator (1A6, 1B9)",
                "A Module 1 game. Amelia has a Factory on Arsia Mons caves (Mars) and a Freighter Stack on Phobos - the other end of the Mars Space Elevator, where Bo's Factory stands. " +
                "Epic Hazard ▸ Mars: roll the Hazard Roll (the die is loaded: a 5, the elevator is built) or pay FINAO; on a 1 the cube is decommissioned and nothing is built. " +
                "Once it stands, the free action ‘Space Elevator’ moves cards and FTs between Amelia's stacks at the two ends (the Factory owners may; Clara needs a permission), and the stock price of both Mars Factories counts double in the endgame.",
                () -> {
                    GameState g = DemoFactory.build();
                    module1(g);
                    Site arsia = StateOps.site(g, "341");
                    arsia.claim = AMELIA;
                    arsia.factory = true;
                    Stack fs = Stack.at(PHOBOS);
                    fs.cards.add(card(g, "M1F163", "b"));
                    pl(g, AMELIA).stacks.freighter = fs;
                    rig(g, 5);
                    return g;
                },
                g -> {
                    need(Elevators.options(g).stream().anyMatch(o -> o.elevator.equals("mars") && o.units.stream().anyMatch(u -> u.key.equals("factory:341")) && o.units.stream().anyMatch(u -> u.key.equals("freighter"))),
                            "the Mars elevator is buildable");
                    Elevators.epicHazard(g, "mars", "freighter", false);
                    need(Elevators.built(g, "mars"), "built with the loaded die");
                });

        add("m2-bernal", "Movement", "Module 2: Bernal Stacks - boosting a Bernal, its Fuel and its move (2B, 2B1, 2B2)",
                "A Module 2 game. Amelia's Kalpana Bernal Stack waits in LEO with its supports and 6 steps of dirt Fuel: Move Bernal (turn panel or dock) with its 3 ▸ 3 thrust triangle, one Burn takes it to the Cycler Space. " +
                "Her Stanford Bernal is also in LEO with Fuel, but only ONE Bernal Stack may be used per Turn (2B2d) - and a Bernal keeps its Fuel only while it is the flying one: moving the other Bernal forfeits its Fuel (house rule). " +
                "Another Bernal card is in her Hand: Boost it (the dialog asks which Figure) and it arrives in LEO as a new Bernal Stack when a Figure is free; otherwise it travels as Cargo. The Home Orbits are marked with stars on the map.",
                () -> {
                    GameState g = DemoFactory.build();
                    module2(g);
                    Player a = pl(g, AMELIA);
                    for (String[] spec : new String[][] {{BernalStack.KALPANA, "M2B170"}, {BernalStack.STANFORD, "M2B171"}}) {
                        Stack s = Stack.at(LEO);
                        // card() makes each id exist once; the two stacks share the same support cards on purpose (no ET limit here)
                        s.cards.add(CardInst.patent(spec[1], "w", Operations.newUid(g)));
                        s.cards.add(CardInst.patent("CG105", "b", Operations.newUid(g)));
                        s.cards.add(CardInst.patent("CD092", "w", Operations.newUid(g)));
                        a.stacks.set(spec[0], s);
                        StateOps.syncFuelDry(a, spec[0]);
                        FuelTrack.addFuel(s.fuel, 6, "dirt");
                        s.fuel.grade = "dirt";
                        Movement.saveEngine(g, 0, java.util.Map.of("0:gen", 1), spec[0]); // the Bernal fires with its generator (a built engine, J1c)
                    }
                    a.hand.add("M2B172");
                    a.aquas = Math.max(a.aquas, 20);
                    return g;
                },
                g -> {
                    Player a = pl(g, AMELIA);
                    need(a.stacks.kalpana != null && a.stacks.stanford != null, "two Bernal Stacks");
                    Movement.Plan pl = Movement.plan(g, 0, false, null, BernalStack.KALPANA);
                    need(pl.ok, "the Kalpana can be activated: " + pl.reason);
                    Movement.start(g, 0, false, null, BernalStack.KALPANA);
                    need(option(g, LEO_BURN).legal, "a Burn to the Cycler Space");
                });

        add("m2-anchor", "Operations", "Module 2: Anchoring, the Home Bernal and Dirtsides (2A5, 2B, 2B3, 2B6)",
                "A Module 2 game. Amelia's Kalpana Bernal sits at the Cycler (a Home Orbit) with its generator and radiator: Operation ▸ Anchor makes it her Home Bernal - the supports are decommissioned, a dome goes on it, her Aquas and Crew move to the Bank there, her faction privilege unlocks, +1 Aqua profit every Turn, and she may boost to the Home Bernal for double cost. " +
                "Her Stanford Bernal waits at the Lagrange Space next to Phobos, where Bo has a Factory: anchoring there makes it a Dirtside of her Stanford (a foreign Factory still counts). Once anchored, Free actions ▸ Unanchor strips a Bernal again (a Home Bernal returns the Bank to LEO). " +
                "A third Bernal card is in her Hand: with a Home Bernal she can build it there for 10 Aquas. Dirtside Ascent (Operation) moves a stack from a Dirtside up to its Bernal.",
                () -> {
                    GameState g = DemoFactory.build();
                    module2(g);
                    Player a = pl(g, AMELIA);
                    for (String[] spec : new String[][] {{BernalStack.KALPANA, "M2B170", LEO_BURN}, {BernalStack.STANFORD, "M2B171", "152"}}) {
                        Stack s = Stack.at(spec[2]);
                        s.cards.add(CardInst.patent(spec[1], "w", Operations.newUid(g)));
                        s.cards.add(CardInst.patent("CG105", "b", Operations.newUid(g)));
                        s.cards.add(CardInst.patent("CD092", "w", Operations.newUid(g)));
                        a.stacks.set(spec[0], s);
                        StateOps.syncFuelDry(a, spec[0]);
                    }
                    a.hand.add("M2B172");
                    a.aquas = Math.max(a.aquas, 20);
                    return g;
                },
                g -> {
                    Player a = pl(g, AMELIA);
                    need(StateOps.site(g, PHOBOS).factory && pl(g, AMELIA).stacks.stanford != null, "a Factory at Phobos and the Stanford Bernal");
                    var k = BernalStack.anchorOpt(g, a, BernalStack.KALPANA, false);
                    need(k.ok && k.home, "the Kalpana can anchor at the Cycler: " + k.reason);
                    var s = BernalStack.anchorOpt(g, a, BernalStack.STANFORD, false);
                    need(s.ok && !s.home && s.dirtsides.size() == 1, "the Stanford can anchor next to Phobos: " + s.reason);
                    BernalStack.anchor(g, BernalStack.KALPANA, false);
                    need(BernalStack.hasHome(a) && a.stacks.kalpana.cards.stream().noneMatch(c -> c.crew == null && !Colonists.isColonist(c) && !BernalStack.isBernalCard(c)), "a Home Bernal with its supports gone");
                });

        add("m2-colonists", "Operations", "Module 2: Colonists - exomigration, Homesteading, professions (2A4, 2A6, 2C)",
                "A Module 2 game. Amelia's Kalpana is her anchored Home Bernal at the Cycler: it allows 1 Colonist, and exomigration has just brought Malcolm (an Industrialist Human) into the Bank there. " +
                "She has a Factory without a Colony on Nereus, a Black-Side card in her Bank and a Robot Colonist in her Hand (Robots in a Hand do not count). Operation ▸ Homesteading: the Black-Side card goes to the bottom of its deck, a Colony dome goes on Nereus and Malcolm returns to the queue - then exomigration brings the next Human (a Robot drawn on the way goes into the Hand). " +
                "Free actions ▸ Unanchor discards Colonists down to the new limit; Murder/Suicide on a Human Colonist is a Felony. The colonist queue is arranged so you can see a Robot being drawn into the Hand.",
                () -> {
                    GameState g = DemoFactory.build();
                    module2(g);
                    Player a = pl(g, AMELIA);
                    Stack k = Stack.at(LEO_BURN);
                    k.cards.add(CardInst.patent("M2B170", "w", Operations.newUid(g)));
                    k.anchored = Operations.newUid(g);
                    a.stacks.kalpana = k;
                    for (int i = a.stacks.leo.cards.size() - 1; i >= 0; i--) if (a.stacks.leo.cards.get(i).crew != null) k.cards.add(a.stacks.leo.cards.remove(i));
                    StateOps.site(g, NEREUS).factory = true;
                    StateOps.site(g, NEREUS).claim = AMELIA;
                    a.stacks.leo.cards.add(CardInst.patent("CG105", "b", Operations.newUid(g)));
                    a.hand.add("M2C194");
                    g.colonists.removeAll(List.of("M2C183", "M2C196", "M2C181"));
                    g.colonists.addAll(0, List.of("M2C183", "M2C196", "M2C181"));
                    Colonists.refill(g, a);
                    return g;
                },
                g -> {
                    Player a = pl(g, AMELIA);
                    need(Colonists.count(a) == 1 && Colonists.limit(g, a) == 1, "one Colonist for one Anchored Bernal");
                    need(a.stacks.kalpana.cards.stream().anyMatch(c -> "M2C183".equals(c.id)), "Malcolm lives in the Home Bernal");
                    var h = Colonists.homesteadInfo(g, a);
                    need(!h.cards.isEmpty() && h.sites.stream().anyMatch(s -> s.site().equals(NEREUS)) && !h.colonists.isEmpty(), "Homesteading is possible");
                    Colonists.homestead(g, h.cards.get(0).key(), h.cards.get(0).idx(), NEREUS, h.colonists.get(0).uid());
                    need(StateOps.site(g, NEREUS).colony && Colonists.count(a) == 1, "a Colony dome, and a new Colonist by exomigration");
                    need(a.hand.contains("M2C196"), "the Robot drawn on the way went to the Hand");
                });

        add("m1-freighter-move", "Movement", "Module 1: moving the Freighter Stack (1B4)",
                "A Module 1 game. Amelia's Freighter Stack (a Z-Pinch freighter: 1 Bonus Pivot, no Fuel) floats at the Lagrange Space by Ceres; her Rocket is still in LEO. " +
                "Move Freighter (turn panel or dock): net thrust 1 = one Burn, then it coasts - the Burn Space next door leads to a Hohmann, where the Bonus Pivot turns for free. " +
                "Tick “Clara gives permission” (her Powersat, N4a) for net thrust 2: two Burns or one paid Pivot. Aegis moonlet (Size 1) is a landing at any time; Minerva (Size 3) is not, without factory-assist.",
                () -> {
                    GameState g = DemoFactory.build();
                    module1(g);
                    Stack fs = Stack.at(CERES_L);
                    fs.cards.add(card(g, "M1F167", "b"));
                    pl(g, AMELIA).stacks.freighter = fs;
                    return g;
                },
                g -> {
                    Player a = pl(g, AMELIA);
                    need(a.stacks.freighter != null && CERES_L.equals(a.stacks.freighter.node), "a Freighter Stack by Ceres");
                    Movement.Plan own = Movement.freighterPlan(g, null);
                    need(own.ok && own.net == 1 && own.pivots == 1, "net 1 and a Bonus Pivot");
                    Movement.PlanOpts push = new Movement.PlanOpts();
                    push.push = true;
                    need(StateOps.hasPowersat(g, pl(g, CLARA)) && Movement.freighterPlan(g, push).net == 2, "a negotiated push: net 2");
                    Movement.startFreighter(g, null);
                    need(option(g, "355").legal && option(g, "350").legal && !option(g, "349").legal, "a Burn, a Size 1 landing, no Size 3 landing");
                });

        add("m1-mobile", "Movement", "Module 1: Mobile Factories, the big cube swap, the Freighter's loss (1B6-1B8)",
                "A Module 1 game. Amelia's Freighter is promoted (a Z-Pinch Target Fusion fleet): every cube of hers now moves like it, once per Turn each. Her Factory cube on Minerva (a Size 3 Claim, no Colony) can lift off by itself - the Factory is abandoned (the stock price of its type falls back to 10 if it was the last) - and a Mobile Factory already floats by Ceres: it can land on any Claim of Size 5 or less, on top of her own free Claim it becomes a Factory again. " +
                "Her Freighter Stack at Aegis is empty, so the big cube can swap places with a small cube (free action ‘Swap big cube’). Decommission the Freighter card (voluntary, from its stack) to see the 1B7a decision: the big cube replaces a small cube, or the card goes back to the Hand.",
                () -> {
                    GameState g = DemoFactory.build();
                    module1(g);
                    Player a = pl(g, AMELIA);
                    Site minerva = StateOps.site(g, MINERVA);
                    minerva.claim = AMELIA;
                    minerva.factory = true;
                    Stack fs = Stack.at(AEGIS);
                    fs.cards.add(card(g, "M1F167", "p"));
                    a.stacks.freighter = fs;
                    com.hf4all.game.model.Mobile e = com.hf4all.game.model.Mobile.at(MobileFactory.ENTRY + Operations.newUid(g), CERES_L);
                    a.stacks.set(e.id, e);
                    return g;
                },
                g -> {
                    Player a = pl(g, AMELIA);
                    need(MobileFactory.active(g, a), "a promoted Freighter");
                    need(MobileFactory.cubes(g, a).size() == 2 && MobileFactory.cubes(g, a).stream().allMatch(c -> c.ok), "two cubes that can move");
                    need(MobileFactory.swapProblem(g, a) == null, "an empty Freighter Stack to swap with");
                    Movement.startMobile(g, "mfc:" + MINERVA, null);
                    need(option(g, CERES_L).legal, "a self-assisted liftoff from Minerva");
                });

        /* -------------------------------------------------------- Free actions (G) */
        add("fa-fuel", "Free actions", "Fuel and cargo (G1, G2)",
                "Amelia's Rocket and Outpost 1 are in LEO with FTs and a heavy radiator: load fuel, FT ↔ fuel, jettison, turn the radiator light, swap the Rocket with the Outpost.",
                () -> {
                    GameState g = DemoFactory.build();
                    Player a = pl(g, AMELIA);
                    CardInst rad = card(g, "CD093", "w");
                    rad.orient = "heavy";
                    a.stacks.rocket.cards.add(rad);
                    a.stacks.rocket.fts = 4;
                    StateOps.syncRocketDry(a);
                    Stack o = Stack.at(LEO);
                    o.cards.add(card(g, "CG119", "b"));
                    o.fts = 3;
                    a.stacks.out1 = o;
                    return g;
                },
                g -> need(pl(g, AMELIA).stacks.rocket.ftsOr0() > 0 && pl(g, AMELIA).stacks.out1 != null, "FTs and an Outpost"));
        add("fa-glory", "Free actions", "Take a glory chit (G5)",
                "Amelia's Crew has just landed on Ceres, which no Human visited: Free actions ▸ Take glory.",
                () -> {
                    GameState g = DemoFactory.build();
                    pl(g, AMELIA).stacks.rocket.node = CERES;
                    g.turn.gloryEligible = CERES;
                    return g;
                },
                g -> need(Boolean.TRUE.equals(g.glory.get("ceres")) && CERES.equals(g.turn.gloryEligible), "glory eligible"));
        add("fa-colony", "Free actions", "Build a Colony (G3)",
                "Amelia's Crew is at her Factory on Nereus: Free actions ▸ Build colony (the Crew is decommissioned).",
                () -> {
                    GameState g = DemoFactory.build();
                    StateOps.site(g, NEREUS).factory = true;
                    pl(g, AMELIA).stacks.rocket.node = NEREUS;
                    return g;
                },
                g -> need(StateOps.site(g, NEREUS).factory && NEREUS.equals(StateOps.crewLocation(g, pl(g, AMELIA)).node()), "crew at own factory"));
        add("fa-claim-jump", "Free actions", "Claim jump (Felony, G4)",
                "Bo (Felonious) has flown his Crew to Amelia's Claim on Nereus; no Human of hers is there: Free actions ▸ Claim jump.",
                () -> {
                    GameState g = DemoFactory.build();
                    pl(g, BO).stacks.rocket.node = NEREUS;
                    turnOf(g, BO);
                    return g;
                },
                g -> need(StateOps.canFelony(g, pl(g, BO)) && NEREUS.equals(StateOps.crewLocation(g, pl(g, BO)).node()), "Bo's crew on Nereus"));
        add("fa-murder", "Free actions", "Murder / Suicide (Felony)",
                "Bo's Rocket at Deimos carries his Crew and Amelia's: Free actions ▸ Murder/Suicide - decommission either.",
                () -> {
                    GameState g = DemoFactory.build();
                    Player a = pl(g, AMELIA);
                    CardInst crew = a.stacks.rocket.cards.remove(0);
                    StateOps.syncRocketDry(a);
                    pl(g, BO).stacks.rocket.cards.add(crew);
                    StateOps.syncRocketDry(pl(g, BO));
                    turnOf(g, BO);
                    return g;
                },
                g -> need(Actions.murderOptions(g).stream().filter(o -> o.ok).count() >= 2, "two victims"));
        add("fa-glitch-repair", "Free actions", "Glitch repair (G7)",
                "Clara's Crew has reached her glitched Outpost on Vesta: Free actions ▸ Repair glitch.",
                () -> {
                    GameState g = DemoFactory.build();
                    Player c = pl(g, CLARA);
                    CardInst crew = c.stacks.leo.cards.remove(0);
                    c.stacks.out2.cards.add(0, crew);
                    turnOf(g, CLARA);
                    return g;
                },
                g -> need(pl(g, CLARA).stacks.out2.glitch && StateOps.humansAt(g, VESTA).contains(CLARA), "human at the glitch"));
        add("fa-dirt", "Free actions", "Dirt refuel (G1c)",
                "Amelia's Rocket is at her Nereus Factory with a Pulsed Plasmoid (dirt thruster): Free actions ▸ Dirt refuel.",
                () -> {
                    GameState g = DemoFactory.build();
                    StateOps.site(g, NEREUS).factory = true;
                    rocket(g, AMELIA, NEREUS, 2, card(g, "CT047", "b"));
                    return g;
                },
                g -> need(Actions.dirtRefuelInfo(g).ok, "dirt refuel"));
        add("fa-mooncable", "Free actions", "Mooncable (NASRDA privilege)",
                "Amelia plays NASRDA Astronauts here: her Rocket in LEO has a dirt thruster - Free actions ▸ Mooncable.",
                () -> {
                    GameState g = DemoFactory.build();
                    Player a = pl(g, AMELIA);
                    a.crew = "CR";
                    a.face = 1;
                    a.faction = "NASRDA Astronauts";
                    a.privilege = "mooncable";
                    a.stacks.rocket.cards.set(0, CardInst.crew("CR", 1, a.stacks.rocket.cards.get(0).uid));
                    a.stacks.rocket.cards.add(card(g, "CT047", "b"));
                    StateOps.syncRocketDry(a);
                    return g;
                },
                g -> need(StateOps.privilegeActive(g, pl(g, AMELIA), "mooncable"), "mooncable"));
        add("fa-heroism", "Free actions", "Heroism vote (L c)",
                "Free actions ▸ Heroism vote: nominate a player; the table votes.",
                DemoFactory::build,
                g -> need(g.config.heroism && g.heroism.containsValue(null), "unawarded chits"));
        add("fa-discard", "Free actions", "Discard your Factory or Claim (G6a)",
                "Click Nereus on the map: Amelia may discard her Factory cube or her Claim disk there.",
                () -> { GameState g = DemoFactory.build(); StateOps.site(g, NEREUS).factory = true; return g; },
                g -> need(StateOps.site(g, NEREUS).claim == AMELIA, "own claim"));

        /* ------------------------------------------------------ Year end, events (K) */
        add("ev-year-end", "Year end & events", "End of the cycle: seniority and the 1st Player",
                "Amelia is the last player of the year: End turn. The Sunspot Cube passes START, a Seniority Disk is removed and the new year starts with Bo, the 1st Player.",
                () -> { GameState g = DemoFactory.build(); g.cyclePos = 11; g.seniority = 3; return g; },
                g -> {
                    int year = g.year;
                    Events.endTurn(g);
                    need(g.seniority == 2 && g.cyclePos == 0 && g.year == year + 1 && g.current == g.firstPlayer && g.gameOver == null, "new year with the 1st Player");
                });
        add("ev-glitch", "Year end & events", "Glitch event: choose the stack (K2b)",
                "End turn: loaded Event Roll 3 - Glitch. Amelia's two Outposts away from Humans tie: she chooses which one is glitched.",
                () -> {
                    GameState g = DemoFactory.build();
                    Player a = pl(g, AMELIA);
                    Stack o1 = Stack.at(LEO_BURN), o2 = Stack.at(LEO_AEROBRAKE);
                    o1.cards.addAll(List.of(card(g, "CG119", "b"), card(g, "CD097", "w")));
                    o2.cards.addAll(List.of(card(g, "CF071", "w"), card(g, "CB065", "w")));
                    a.stacks.out1 = o1;
                    a.stacks.out2 = o2;
                    g.cyclePos = 8;
                    rig(g, 3);
                    return g;
                },
                g -> { Events.endTurn(g); need(g.pending != null && g.pending.type.equals("glitchEvent"), "glitch tie"); });
        add("ev-pad", "Year end & events", "Pad explosion: choose the lost card (K2c)",
                "End turn: loaded Event Roll 4 - Pad Explosion. Clara and Amelia each have tied heaviest cards in LEO: each chooses which one is lost.",
                () -> { GameState g = DemoFactory.build(); g.cyclePos = 8; rig(g, 4); return g; },
                g -> { Events.endTurn(g); need(g.pending != null && g.pending.type.equals("padExplosion") && g.pending.queue.size() == 2, "two pad choices"); });
        add("ev-budget", "Year end & events", "Budget cuts: everyone discards (K2)",
                "End turn: loaded Event Roll 5 in the yellow season - Budget Cuts. Each player with a Hand discards a card of their choice, in turn order.",
                () -> { GameState g = DemoFactory.build(); g.cyclePos = 4; rig(g, 5); return g; },
                g -> { Events.endTurn(g); need(g.pending != null && g.pending.type.equals("budgetCuts"), "budget cuts"); });
        add("ev-flare", "Year end & events", "Solar flare (K2d)",
                "Amelia's Rocket waits in open space by Earth. End turn: loaded Event Roll 5 in the red season and CME severity 6 - unshielded cards burn.",
                () -> {
                    GameState g = DemoFactory.build();
                    pl(g, AMELIA).stacks.rocket.node = OPEN_SPACE;
                    g.cyclePos = 6;
                    rig(g, 5, 6);
                    return g;
                },
                g -> { Events.endTurn(g); need(g.booms != null && !g.booms.isEmpty(), "flare losses"); });
        add("ev-anarchy", "Year end & events", "Anarchy (K2e)",
                "End turn: loaded Event Roll 5 in the blue season - Anarchy: everyone is Felonious until the blue season ends.",
                () -> { GameState g = DemoFactory.build(); g.cyclePos = 10; rig(g, 5); return g; },
                g -> { Events.endTurn(g); need(g.anarchy, "anarchy"); });
        add("ev-kreutz", "Year end & events", "Kreutz sungrazer melts",
                "Amelia has an Outpost on the Kreutz Sungrazer. End turn: the yellow season ends, the comet passes perihelion and the Outpost is lost.",
                () -> {
                    GameState g = DemoFactory.build();
                    Stack o = Stack.at(KREUTZ);
                    o.cards.addAll(List.of(card(g, "CB062", "b"), card(g, "CG119", "b")));
                    o.fts = 3;
                    pl(g, AMELIA).stacks.out1 = o;
                    g.cyclePos = 5;
                    return g;
                },
                g -> { Events.endTurn(g); need(g.booms != null && g.booms.stream().anyMatch(b -> "kreutz sungrazer".equals(b.why())), "comet losses"); });
        add("ev-game-end", "Year end & events", "End of the game and final scores (M)",
                "The last Seniority Disk is on the track: Amelia ends the turn and the game ends with the final scores.",
                () -> { GameState g = DemoFactory.build(); g.cyclePos = 11; g.seniority = 1; return g; },
                g -> { Events.endTurn(g); need(g.gameOver != null, "game over"); });

        /* ----------------------------------------------------------- Negotiation (N) */
        add("deal", "Negotiation", "A deal between players (N)",
                "Bo's Rocket is in LEO next to Amelia's: 🤝 Deal - trade Aquas, Hand cards, cards and FTs between the Rockets, a whole stack or a Claim.",
                () -> { GameState g = DemoFactory.build(); pl(g, BO).stacks.rocket.node = LEO; return g; },
                g -> need(LEO.equals(pl(g, BO).stacks.rocket.node) && LEO.equals(pl(g, AMELIA).stacks.rocket.node), "rockets together"));
    }

    /* ---------------------------------------------------------------- access */

    public static List<Info> list() {
        List<Info> out = new ArrayList<>();
        for (Def d : DEFS) out.add(d.info());
        return out;
    }

    public static Info info(String id) { return def(id).info(); }

    /** A new game in the scenario's position, with the scenario noted in the log. */
    public static GameState build(String id) {
        Def d = def(id);
        GameState g = d.build().get();
        if (!d.info().id().equals("classic")) Dice.log(g, "Scenario: " + d.info().title() + " - " + d.info().text(), null, "system");
        return g;
    }

    /** Runs the scenario's check on g (tests): throws when its decision is not reachable. */
    static void check(String id, GameState g) { def(id).check().accept(g); }

    private static Def def(String id) {
        for (Def d : DEFS) if (d.info().id().equals(id)) return d;
        throw new RuleError("Unknown demo scenario " + id + ".");
    }

    /* --------------------------------------------------------------- helpers */

    private static void need(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("Scenario not ready: " + what);
    }

    /** Turn the demo game into a Module 1 game: the module in play and its decks, as {@code StateOps.newGame} makes them. */
    private static void module1(GameState g) {
        g.config.modules = new ArrayList<>(List.of("m1"));
        for (String d : StateOps.patentDecks(g)) {
            if (g.decks.containsKey(d)) continue;
            List<String> ids = new ArrayList<>();
            for (var c : GameData.get().cards.deck(d)) ids.add(c.id);
            g.decks.put(d, Dice.shuffle(g, ids));
        }
    }

    /** Turn the demo game into a Module 2 game: the module in play, its Bernal deck and the Colonist queue. */
    private static void module2(GameState g) {
        g.config.modules = new ArrayList<>(List.of("m2"));
        for (String d : StateOps.patentDecks(g)) {
            if (g.decks.containsKey(d)) continue;
            List<String> ids = new ArrayList<>();
            for (var c : GameData.get().cards.deck(d)) ids.add(c.id);
            g.decks.put(d, Dice.shuffle(g, ids));
        }
        List<String> col = new ArrayList<>();
        for (var c : GameData.get().cards.deck(com.hf4all.game.data.CardDb.COLONIST_DECK)) col.add(c.id);
        g.colonists = Dice.shuffle(g, col);
    }

    private static Player pl(GameState g, int i) { return g.players.get(i); }

    private static CardInst last(Stack s) { return s.cards.get(s.cards.size() - 1); }

    private static int index(Stack s, String id) {
        for (int i = 0; i < s.cards.size(); i++) if (id.equals(s.cards.get(i).id)) return i;
        throw new IllegalStateException("No " + id + " in the stack.");
    }

    /** A card taken out of every deck, Hand and stack, so it exists once, as a new instance. */
    private static CardInst card(GameState g, String id, String side) {
        for (List<String> deck : g.decks.values()) deck.remove(id);
        for (Player p : g.players) {
            p.hand.remove(id);
            for (String k : StateOps.STACKS) {
                Stack s = p.stacks.get(k);
                if (s != null && s.cards.removeIf(c -> id.equals(c.id)) && k.equals("rocket")) StateOps.syncRocketDry(p);
            }
        }
        return CardInst.patent(id, side, Operations.newUid(g));
    }

    /** Player pi's Rocket at node: their Crew, the given cards and `tanks` of water. */
    private static void rocket(GameState g, int pi, String node, int tanks, CardInst... cards) {
        Player p = pl(g, pi);
        StateOps.CrewLoc at = StateOps.crewLocation(g, p);
        CardInst crew = g.players.get(at.pi()).stacks.get(at.key()).cards.remove(at.idx());
        Stack s = Stack.at(node);
        s.cards.add(crew);
        s.cards.addAll(Arrays.asList(cards));
        p.stacks.rocket = s;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(s.fuel, tanks, "water");
        for (Player q : g.players) StateOps.cleanupStacks(g, q);
    }

    /** Player pi's Rocket at node without the Crew (it goes back to LEO): the given cards and `tanks` of water. */
    private static void probe(GameState g, int pi, String node, int tanks, CardInst... cards) {
        Player p = pl(g, pi);
        StateOps.CrewLoc at = StateOps.crewLocation(g, p);
        if (at != null && !(at.pi() == pi && at.key().equals("leo"))) {
            CardInst crew = g.players.get(at.pi()).stacks.get(at.key()).cards.remove(at.idx());
            if (p.stacks.leo == null) p.stacks.leo = Stack.at(LEO);
            p.stacks.leo.cards.add(crew);
        }
        Stack s = Stack.at(node);
        s.cards.addAll(Arrays.asList(cards));
        p.stacks.rocket = s;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(s.fuel, tanks, "water");
        for (Player q : g.players) StateOps.cleanupStacks(g, q);
    }

    private static Movement.MoveOption option(GameState g, String to) {
        return Movement.options(g).stream().filter(o -> o.to.equals(to)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Scenario not ready: no move to " + to));
    }

    private static void turnOf(GameState g, int pi) {
        g.current = pi;
        g.turn = Turn.fresh();
    }

    /** Set the RNG so the next d6 rolls come up as given (a loaded die). */
    private static void rig(GameState g, int... d6) {
        GameState t = new GameState();
        for (long r = 1; r < 50_000_000L; r++) {
            t.rng = r;
            boolean ok = true;
            for (int v : d6) if (1 + Dice.nextInt(t, 6) != v) { ok = false; break; }
            if (ok) { g.rng = r; return; }
        }
        throw new IllegalStateException("No RNG state rolls " + Arrays.toString(d6));
    }
}
