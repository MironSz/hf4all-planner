package com.hf4all.game.bot.portfolio;

import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.ContractEvaluator;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Features;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Synergy Type 2 — Spatial & Mission Bundling:
 * Attaches compatible low-overhead piggybacks onto top Rocket projects to form composite {@link MpcProject.Kind#BUNDLE} projects:
 * <ul>
 *   <li>Boarding colocated idle Colonists (Prospector, Industrialist, Engineer, Miner) onto the Rocket
 *       when heading to Sites, Factories, or the Outer Cluster (maximizing Colonist free actions!).</li>
 *   <li>Unclaimed Zone Glory synergy when Crew has no glory chit and target is in an unclaimed zone.</li>
 *   <li>Loading a held Contract card when Rocket is at the Bank and the contract destination matches the mission zone.</li>
 * </ul>
 */
public final class PiggybackBundler {

    private PiggybackBundler() {}

    public static List<MpcProject> bundle(GameState g, int seat, Regime reg, ShadowPrices prices,
                                          PortfolioConfig cfg, ContractEvaluator contractEval,
                                          List<MpcProject> baseProjects) {
        List<MpcProject> out = new ArrayList<>(baseProjects);
        Player p = g.players.get(seat);
        Stack rocket = p.stacks.rocket;
        if (rocket == null || rocket.cards.isEmpty() || rocket.node == null) return out;

        GameMap map = GameData.get().map;
        String rNode = rocket.node;
        boolean atBank = StateOps.atBank(p, rNode);
        List<ColonistPick> availableColonists = findColocatedIdleColonists(p, rNode);

        List<MpcProject> rocketProjects = new ArrayList<>();
        for (MpcProject proj : baseProjects) {
            if (!proj.requiredSlots().contains("rocket")) continue;
            if (proj.kind() == MpcProject.Kind.RECOVER || proj.kind() == MpcProject.Kind.BUNDLE) continue;
            rocketProjects.add(proj);
        }
        rocketProjects.sort((a, b) -> Double.compare(b.roi(prices), a.roi(prices)));

        int maxToBundle = Math.min(cfg.maxPiggybackParents, rocketProjects.size());
        for (int i = 0; i < maxToBundle; i++) {
            MpcProject bundled = tryBundle(g, seat, reg, prices, cfg, contractEval,
                    rocketProjects.get(i), availableColonists, atBank, map);
            if (bundled != null) out.add(bundled);
        }
        return out;
    }

    private record ColonistPick(String sourceStack, int uid, String profession, int mass) {}

    private static List<ColonistPick> findColocatedIdleColonists(Player p, String rNode) {
        List<ColonistPick> picks = new ArrayList<>();
        for (String key : StateOps.STACKS) {
            if ("rocket".equals(key)) continue;
            Stack s = p.stacks.get(key);
            if (s == null || s.cards.isEmpty()) continue;
            String sNode = StateOps.stackNode(p, key);
            if (!rNode.equals(sNode)) continue;
            for (CardInst c : s.cards) {
                if (!Colonists.isColonist(c)) continue;
                String prof = Cards.stats(c).profession;
                if (prof == null) continue;
                picks.add(new ColonistPick(key, c.uid, prof, Cards.stats(c).massOr0()));
            }
        }
        return picks;
    }

    private static MpcProject tryBundle(GameState g, int seat, Regime reg, ShadowPrices prices,
                                        PortfolioConfig cfg, ContractEvaluator contractEval,
                                        MpcProject base, List<ColonistPick> colonists,
                                        boolean atBank, GameMap map) {
        Player p = g.players.get(seat);
        Stack rocket = p.stacks.rocket;
        if (rocket == null) return null;

        double bonusVp = 0.0;
        double bonusCap = 0.0;
        List<ColonistPick> toBoard = new ArrayList<>();
        Set<Integer> extraUids = new HashSet<>();
        StringBuilder tag = new StringBuilder();

        boolean hasProsp = hasProfession(rocket, "prospector");
        boolean hasInd = hasProfession(rocket, "industrialist");
        boolean hasEng = hasProfession(rocket, "engineer");
        boolean hasMiner = hasProfession(rocket, "miner");

        boolean hasGw = rocket.cards.stream().anyMatch(Isotope::isGw);
        int extraMass = 0;
        int maxExtraMass = hasGw ? 4 : 2;

        // Check if Rocket actually has enough thrust margin to carry extra mass safely
        int maxThrust = 0;
        for (Engines.Handle h : Engines.of(g, "rocket")) maxThrust = Math.max(maxThrust, h.net());

        for (ColonistPick col : colonists) {
            if (extraMass + col.mass > maxExtraMass) continue;
            if (maxThrust <= 1 && col.mass > 0) continue;
            boolean useful = false;
            double capVal = 0.0;
            switch (col.profession) {
                case "prospector" -> {
                    if (!hasProsp && (base.kind() == MpcProject.Kind.FACTORY
                            || base.kind() == MpcProject.Kind.DIRTSIDE_LAB
                            || base.kind() == MpcProject.Kind.COLONY_IMPLANT)) {
                        useful = true;
                        capVal = cfg.colonistValue * 1.3;
                        hasProsp = true;
                    }
                }
                case "industrialist" -> {
                    if (!hasInd && (base.kind() == MpcProject.Kind.FACTORY
                            || base.kind() == MpcProject.Kind.DIRTSIDE_LAB)) {
                        useful = true;
                        capVal = cfg.colonistValue * 1.4;
                        hasInd = true;
                    }
                }
                case "engineer" -> {
                    if (!hasEng && base.kind() == MpcProject.Kind.FACTORY && reg.factoryCount >= 1) {
                        useful = true;
                        capVal = cfg.colonistValue * 0.9;
                        hasEng = true;
                    }
                }
                case "miner" -> {
                    if (!hasMiner && (base.kind() == MpcProject.Kind.FACTORY
                            || base.kind() == MpcProject.Kind.DIRTSIDE_LAB) && reg.factoryCount >= 1) {
                        useful = true;
                        capVal = cfg.colonistValue * 0.8;
                        hasMiner = true;
                    }
                }
            }
            if (useful) {
                toBoard.add(col);
                extraMass += col.mass;
                extraUids.add(col.uid);
                bonusCap += capVal;
                if (tag.length() > 0) tag.append("+");
                tag.append(col.profession);
            }
        }

        // Unclaimed Zone Glory synergy
        if (base.targetNode() != null) {
            GameMap.Node target = map.node(base.targetNode());
            CardInst crew = Features.crewCard(p);
            boolean crewOnRocket = crew != null && rocket.cards.stream().anyMatch(c -> c.uid == crew.uid);
            if (target != null && target.isSite() && crewOnRocket && crew.glory == null) {
                if (Boolean.TRUE.equals(g.glory.get(target.z))) {
                    bonusVp += cfg.gloryBonusVp * 0.6;
                    if (tag.length() > 0) tag.append("+");
                    tag.append("glory:").append(target.z);
                }
            }
        }

        // Held Contract piggyback at Bank when destination is in same zone
        String contractStack = null;
        int contractUid = -1;
        if (atBank && p.contract != null && base.targetNode() != null && contractEval != null) {
            StateOps.CrewLoc cLoc = Contracts.locate(p, p.contract.id);
            if (cLoc != null && !"rocket".equals(cLoc.key())) {
                String side = p.contract.side != null ? p.contract.side : "a";
                int yrsLeft = Math.max(1, p.contract.deadline - g.year);
                ContractEvaluator.Eval ev = contractEval.evaluate(g, seat, p.contract.id, side, yrsLeft, 0, base.reservedAquas());
                if (ev.ok() && !ev.targets().isEmpty()) {
                    String targetZone = map.zoneOf(base.targetNode());
                    boolean sameZone = false;
                    for (String t : ev.targets()) {
                        if (targetZone != null && targetZone.equals(map.zoneOf(t))) { sameZone = true; break; }
                    }
                    if (sameZone && extraMass + ev.mass() <= maxExtraMass + 1) {
                        Stack cs = p.stacks.get(cLoc.key());
                        if (cs != null && cLoc.idx() < cs.cards.size()) {
                            contractStack = cLoc.key();
                            contractUid = cs.cards.get(cLoc.idx()).uid;
                            extraUids.add(contractUid);
                            bonusVp += Math.max(2.0, ev.vp() * 0.5);
                            if (tag.length() > 0) tag.append("+");
                            tag.append("contract");
                        }
                    }
                }
            }
        }

        if (toBoard.isEmpty() && contractStack == null && bonusVp <= 0.0) return null;

        final List<ColonistPick> boardFinal = List.copyOf(toBoard);
        final String cStackFinal = contractStack;
        final int cUidFinal = contractUid;

        Set<String> mergedCards = new HashSet<>(base.reservedCards());
        Set<Integer> mergedUids = new HashSet<>(base.reservedUids());
        mergedUids.addAll(extraUids);

        MpcProject.TurnExecutor exec = ops -> {
            for (ColonistPick col : boardFinal) {
                GameState gs = ops.state();
                if (gs.pending != null || gs.move != null) break;
                Player pp = gs.players.get(ops.me());
                Stack src = pp.stacks.get(col.sourceStack);
                Stack dst = pp.stacks.rocket;
                if (src == null || dst == null) continue;
                if (!dst.node.equals(StateOps.stackNode(pp, col.sourceStack))) continue;
                int idx = findByUid(src, col.uid);
                if (idx >= 0) {
                    ops.exec(Cmd.of("actions.transfer", col.sourceStack, "rocket", List.of(idx), 0, 0)
                            .labeled("piggyback board " + col.profession + " onto Rocket"));
                }
            }
            if (cStackFinal != null) {
                GameState gs = ops.state();
                if (gs.pending == null && gs.move == null) {
                    Player pp = gs.players.get(ops.me());
                    Stack src = pp.stacks.get(cStackFinal);
                    Stack dst = pp.stacks.rocket;
                    if (src != null && dst != null && dst.node.equals(StateOps.stackNode(pp, cStackFinal))) {
                        int idx = findByUid(src, cUidFinal);
                        if (idx >= 0) {
                            ops.exec(Cmd.of("actions.transfer", cStackFinal, "rocket", List.of(idx), 0, 0)
                                    .labeled("piggyback load held contract onto Rocket"));
                        }
                    }
                }
            }
            return base.executor().execute(ops);
        };

        return new MpcProject(
                base.id() + "+bundle",
                MpcProject.Kind.BUNDLE,
                base.priorityClass(),
                base.label() + " [+" + tag + "]",
                base.targetNode(),
                base.requiredSlots(),
                mergedCards,
                mergedUids,
                base.reservedAquas(),
                base.reservedCubes(),
                base.vpGain() + bonusVp,
                base.capabilityGain() + bonusCap,
                base.riskCost(),
                base.etaTurns(),
                base.opsNeeded(),
                base.usesOperationThisTurn(),
                exec,
                base::milestone
        );
    }

    private static boolean hasProfession(Stack s, String prof) {
        if (s == null) return false;
        for (CardInst c : s.cards) {
            if (Colonists.isColonist(c) && prof.equals(Cards.stats(c).profession)) return true;
        }
        return false;
    }

    private static int findByUid(Stack s, int uid) {
        for (int i = 0; i < s.cards.size(); i++) {
            if (s.cards.get(i).uid == uid) return i;
        }
        return -1;
    }
}
