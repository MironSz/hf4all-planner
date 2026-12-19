# Weight Tuning Leaderboard (hybrid, objective=dev)

| Rank | Label | Hash | J | TW+iso | GW | DirtLab | ColPromo | Free | Mean VP | Mean Fact | Ref/Hard/Trunc | Seeds |
|---:|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| 1 | `es-g2-c4[confirm]` | `5ef2bab02b8b` | **167.38** | 4/4 | 3 | 4/4 | 3 | 79 | 48.2 | 2.9 | 0/0/0 | `7,13,23,41` |
| 2 | `es-g1-c1[confirm]` | `5e36430698ee` | **153.28** | 4/4 | 3 | 4/4 | 5 | 67 | 43.3 | 2.3 | 0/0/0 | `7,13,23,41` |
| 3 | `es-g1-c4[confirm]` | `37ba045ca4c9` | **152.09** | 3/4 | 4 | 3/4 | 9 | 78 | 44.2 | 2.6 | 0/0/0 | `7,13,23,41` |
| 4 | `es-g2-c2[confirm]` | `c638efd78dd2` | **151.91** | 4/4 | 1 | 4/4 | 6 | 61 | 41.7 | 2.2 | 0/0/0 | `7,13,23,41` |
| 5 | `es-g1-c3[confirm]` | `48e0c475b469` | **146.51** | 4/4 | 6 | 4/4 | 2 | 63 | 41.7 | 2.2 | 0/0/0 | `7,13,23,41` |
| 6 | `es-g2-c3[confirm]` | `5e75ec3b81a8` | **145.47** | 4/4 | 3 | 4/4 | 4 | 61 | 40.6 | 2.2 | 0/0/0 | `7,13,23,41` |
| 7 | `baseline` | `8ebcfe0f0cf6` | **137.44** | 3/4 | 1 | 4/4 | 5 | 69 | 40.3 | 2.3 | 0/0/0 | `7,13,23,41` |

## Best Parameter Diff vs Baseline
```text
homeBernal.priority: 4.35745 -> 4.08269
endgame.priority: 0.622492 -> 0.613609
handHygiene.priority: 0.151046 -> 0.141522
aquas.priority: 0.155623 -> 0.14581
dirtside.priority: 1.40061 -> 1.31229
dirtside.value: 10 -> 14.7493
dirtside.stageValue.card: 1.46082 -> 2.07723
dirtside.stageValue.built: 1.46082 -> 2.07723
dirtside.stageValue.supported: 1.46082 -> 2.07723
dirtside.stageValue.aboard: 1.02639 -> 1.94305
dirtside.stageValue.atAnchorage: 1.25213 -> 1.97906
dirtside.stageValue.anchored: 1.66951 -> 2.22156
dirtside.stageValue.promoted: 1.66951 -> 2.37397
homeLab.promoValue: 6 -> 5.39956
homeLab.turnCost: 0.8 -> 0.769971
homeLab.minGain: 0 -> -0.705359
futures.priority: 0.311246 -> 0.291621
glitchRepair.priority: 0.466869 -> 0.437431
stuckShip.priority: 0.604184 -> 0.566088
colonies.priority: 0.622492 -> 0.583242
colonies.engineerPerFactoryYear: 0.0352277 -> 0
colonies.prospectorPerYear: 0.08 -> 0.110644
factoryNetwork.planGwMaker: 7.76784 -> 8
factoryNetwork.priority: 2.42772 -> 2.27464
crewHome.priority: 0.311246 -> 0.291621
goodRocket.cruisePriority: 1.40061 -> 1.31229
goodRocket.landerPriority: 1.40061 -> 1.31229
goodRocket.strongPriority: 1.53089 -> 1.43436
goodRocket.pickupPriority: 1.53089 -> 2.87861
freighter.priority: 0.185729 -> 0.174018
elevator.priority: 0.311246 -> 0.291621
powersatGoal.priority: 0.933738 -> 0.874863
gwRocket.priority: 1.89082 -> 1.7716
gwRocket.holdYears: 20 -> 11
promotions.priority: 0.384505 -> 0.20977
```
