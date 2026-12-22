package com.hf4all.game.bot.portfolio;

import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Layer 3 — Portfolio Scheduler:
 * <ul>
 *   <li>Selects 1 Primary project with <b>Commitment + Hysteresis</b> ({@code challenger.roi > committed.roi * (1 + commitBonusShare)}).</li>
 *   <li>Tracks milestone progress for the committed project via <b>Stall Guard</b>; blacklists stalled/failed projects temporarily.</li>
 *   <li>Packs additional compatible <b>Parallel</b> projects whose {@code requiredSlots} are disjoint
 *       and whose combined Aqua/Cube reservations fit available budgets.</li>
 *   <li>Produces the unified {@link Reservations} table respected by auctions, Budget Cuts, and opportunistic fillers.</li>
 * </ul>
 */
public final class PortfolioScheduler {

    public record Schedule(
            MpcProject primary,
            List<MpcProject> parallels,
            Reservations reservations,
            boolean switchedCommitment,
            String reason
    ) {
        public List<MpcProject> allProjects() {
            List<MpcProject> out = new ArrayList<>();
            if (primary != null) out.add(primary);
            out.addAll(parallels);
            return out;
        }
    }

    private final PortfolioConfig cfg;

    private String committedId;
    private String lastMilestone;
    private int stagnantTurns;
    private int lastEvaluatedTurn = -1;
    private final Map<String, Integer> blacklistUntilTurn = new HashMap<>();

    public PortfolioScheduler(PortfolioConfig cfg) {
        this.cfg = cfg;
    }

    /** Temporarily blacklist a project whose execution failed or refused mid-turn. */
    public void markFailed(String projectId, int currentTurn) {
        if (projectId == null) return;
        String base = stripBundle(projectId);
        int until = currentTurn + cfg.blacklistTurns;
        blacklistUntilTurn.put(projectId, until);
        blacklistUntilTurn.put(base, until);
        blacklistUntilTurn.put(base + "+bundle", until);
        if (stripBundle(committedId).equals(base)) {
            committedId = null;
            lastMilestone = null;
            stagnantTurns = 0;
        }
    }

    public String committedId() { return committedId; }
    public int stagnantTurns() { return stagnantTurns; }

    public Schedule schedule(GameState g, ShadowPrices prices, int availableAquas, int freeCubes, List<MpcProject> candidates) {
        int currentTurn = g.turnNo;
        blacklistUntilTurn.entrySet().removeIf(e -> e.getValue() <= currentTurn);

        List<MpcProject> viable = new ArrayList<>();
        for (MpcProject p : candidates) {
            if (p == null) continue;
            if (p.priorityClass() != MpcProject.PriorityClass.EMERGENCY && isBlacklisted(p.id(), currentTurn)) continue;
            viable.add(p);
        }

        if (viable.isEmpty()) {
            if (!candidates.isEmpty() && !blacklistUntilTurn.isEmpty()) {
                blacklistUntilTurn.clear();
                viable.addAll(candidates);
            } else {
                committedId = null;
                lastMilestone = null;
                stagnantTurns = 0;
                return new Schedule(null, List.of(), Reservations.empty(), false, "no viable projects");
            }
        }

        viable.sort(Comparator
                .comparingInt((MpcProject p) -> priorityRank(p.priorityClass()))
                .thenComparing(Comparator.comparingDouble((MpcProject p) -> p.roi(prices)).reversed()));

        MpcProject best = viable.get(0);
        MpcProject committed = findCommitted(viable);

        boolean newTurn = (currentTurn != lastEvaluatedTurn);
        if (newTurn) {
            lastEvaluatedTurn = currentTurn;
            if (committed != null) {
                String ms = committed.milestone(g);
                if (ms != null && ms.equals(lastMilestone)) {
                    stagnantTurns++;
                } else {
                    lastMilestone = ms;
                    stagnantTurns = 0;
                }
                if (stagnantTurns >= cfg.maxStallTurns && committed.priorityClass() != MpcProject.PriorityClass.EMERGENCY) {
                    markFailed(committed.id(), currentTurn);
                    viable.removeIf(p -> isBlacklisted(p.id(), currentTurn));
                    committed = null;
                    if (!viable.isEmpty()) best = viable.get(0);
                }
            } else {
                stagnantTurns = 0;
            }
        }

        MpcProject chosen;
        boolean switched = false;
        String reason;
        double hystMult = 1.0 + cfg.commitBonusShare;

        if (best.priorityClass() == MpcProject.PriorityClass.EMERGENCY) {
            chosen = best;
            switched = !best.id().equals(committedId);
            reason = "EMERGENCY: " + best.label();
        } else if (committed != null) {
            boolean higherClass = priorityRank(best.priorityClass()) < priorityRank(committed.priorityClass());
            double committedRoi = Math.max(0.05, committed.roi(prices));
            double bestRoi = best.roi(prices);
            boolean sameBaseUpgrade = stripBundle(best.id()).equals(stripBundle(committed.id())) && bestRoi >= committedRoi;
            boolean beatsHysteresis = !best.id().equals(committed.id()) && (higherClass || bestRoi > committedRoi * hystMult);

            if (sameBaseUpgrade) {
                chosen = best;
                reason = "bundle upgrade of " + committed.id();
            } else if (beatsHysteresis) {
                chosen = best;
                switched = true;
                reason = String.format(Locale.ROOT, "switch %.2f > %.2f*%.2f (%s)", bestRoi, committedRoi, hystMult, committed.id());
            } else {
                chosen = committed;
                reason = String.format(Locale.ROOT, "hold %s (roi=%.2f, stall=%d)", committed.id(), committedRoi, stagnantTurns);
            }
        } else {
            chosen = best;
            switched = true;
            reason = String.format(Locale.ROOT, "new %s (roi=%.2f)", best.id(), best.roi(prices));
        }

        if (switched || committedId == null) {
            committedId = chosen.id();
            lastMilestone = chosen.milestone(g);
            stagnantTurns = 0;
        }

        Reservations res = Reservations.empty();
        res.claim(chosen);
        boolean opClaimed = chosen.usesOperationThisTurn();
        List<MpcProject> parallels = new ArrayList<>();

        for (MpcProject p : viable) {
            if (p == chosen) continue;
            if (stripBundle(p.id()).equals(stripBundle(chosen.id()))) continue;
            if (p.roi(prices) <= 0.0) continue;
            if (opClaimed && p.usesOperationThisTurn()) continue;
            if (!res.canFit(p, freeCubes)) continue;
            if (p.reservedAquas() > 0 && res.reservedAquas() + p.reservedAquas() > Math.max(availableAquas, res.reservedAquas())) continue;

            boolean uidConflict = false;
            for (int uid : p.reservedUids()) {
                if (res.isUidReserved(uid)) { uidConflict = true; break; }
            }
            if (uidConflict) continue;

            parallels.add(p);
            res.claim(p);
            if (p.usesOperationThisTurn()) opClaimed = true;
            if (parallels.size() >= 3) break;
        }

        return new Schedule(chosen, parallels, res, switched, reason);
    }

    private MpcProject findCommitted(List<MpcProject> viable) {
        if (committedId == null) return null;
        String base = stripBundle(committedId);
        MpcProject sibling = null;
        for (MpcProject p : viable) {
            if (p.id().equals(committedId)) return p;
            if (stripBundle(p.id()).equals(base)) sibling = p;
        }
        return sibling;
    }

    private boolean isBlacklisted(String id, int currentTurn) {
        Integer until = blacklistUntilTurn.get(id);
        return until != null && until > currentTurn;
    }

    private static String stripBundle(String id) {
        if (id == null) return "";
        return id.endsWith("+bundle") ? id.substring(0, id.length() - "+bundle".length()) : id;
    }

    private static int priorityRank(MpcProject.PriorityClass pc) {
        return switch (pc) {
            case EMERGENCY -> 0;
            case PRIMARY -> 1;
            case BACKGROUND -> 2;
        };
    }
}
