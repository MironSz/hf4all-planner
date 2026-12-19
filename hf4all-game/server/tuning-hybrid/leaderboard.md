# Weight Tuning Leaderboard (hybrid, objective=dev)

| Rank | Label | Hash | J | TW+iso | GW | DirtLab | ColPromo | Free | Mean VP | Mean Fact | Ref/Hard/Trunc | Seeds |
|---:|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| 1 | `es-g3-c3[confirm]` | `16ec969754e3` | **152.54** | 4/4 | 2 | 4/4 | 5 | 71 | 44.8 | 2.5 | 0/0/0 | `7,13,23,41` |
| 2 | `es-g1-c3[confirm]` | `0d26ad119fb3` | **143.90** | 4/4 | 3 | 4/4 | 3 | 55 | 44.3 | 2.2 | 0/0/0 | `7,13,23,41` |
| 3 | `es-g3-c1[confirm]` | `2debf27a4cbb` | **143.39** | 4/4 | 3 | 4/4 | 3 | 57 | 43.6 | 2.2 | 0/0/0 | `7,13,23,41` |
| 4 | `es-g2-c2[confirm]` | `0d2f0616be43` | **141.03** | 4/4 | 3 | 4/4 | 2 | 55 | 44.4 | 2.2 | 0/0/0 | `7,13,23,41` |
| 5 | `baseline` | `67b28ff6af95` | **127.99** | 3/4 | 3 | 3/4 | 2 | 58 | 43.5 | 2.3 | 0/0/0 | `7,13,23,41` |

## Best Parameter Diff vs Baseline
```text
homeBernal.priority: 4.31473 -> 4.35745
endgame.priority: 0.616391 -> 0.622492
handHygiene.priority: 0.149565 -> 0.151046
aquas.priority: 0.154098 -> 0.155623
dirtside.priority: 1.38688 -> 1.40061
dirtside.stageValue.card: 1.4 -> 1.46082
dirtside.stageValue.built: 1.4 -> 1.46082
dirtside.stageValue.supported: 1.4 -> 1.46082
dirtside.stageValue.aboard: 1.4 -> 1.02639
dirtside.stageValue.atAnchorage: 1.2 -> 1.25213
dirtside.stageValue.anchored: 1.6 -> 1.66951
dirtside.stageValue.promoted: 1.6 -> 1.66951
futures.priority: 0.308195 -> 0.311246
glitchRepair.priority: 0.462293 -> 0.466869
siteMap.wSpec.M: 0.5 -> 0.405761
stuckShip.priority: 0.598261 -> 0.604184
colonies.priority: 0.616391 -> 0.622492
colonies.engineerPerFactoryYear: 0.05 -> 0.0352277
factoryNetwork.nextFactoryShare: 0.8 -> 0.494513
factoryNetwork.planGwMaker: 8 -> 7.76784
factoryNetwork.priority: 2.40392 -> 2.42772
factoryNetwork.duplicateTypePenalty: 3 -> 2.50931
crewHome.priority: 0.308195 -> 0.311246
goodRocket.cruisePriority: 1.38688 -> 1.40061
goodRocket.landerPriority: 1.38688 -> 1.40061
goodRocket.strongPriority: 1.51588 -> 1.53089
goodRocket.pickupPriority: 1.51588 -> 1.53089
freighter.priority: 0.308195 -> 0.185729
elevator.priority: 0.308195 -> 0.311246
powersatGoal.priority: 0.924586 -> 0.933738
gwRocket.priority: 1.87229 -> 1.89082
promotions.priority: 0.462293 -> 0.384505
promotions.twValue: 13 -> 10
```
