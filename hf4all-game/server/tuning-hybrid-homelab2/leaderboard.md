# Weight Tuning Leaderboard (hybrid, objective=dev)

| Rank | Label | Hash | J | TW+iso | GW | DirtLab | ColPromo | Free | Mean VP | Mean Fact | Ref/Hard/Trunc | Seeds |
|---:|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| 1 | `es-g7-c2[confirm]` | `843f0aa8750c` | **157.91** | 3/4 | 2 | 4/4 | 8 | 67 | 42.8 | 2.0 | 0/0/0 | `59479,87922,41604,54316` |
| 2 | `es-g7-c3[confirm]` | `0ae6afdb2f00` | **157.83** | 4/4 | 2 | 3/4 | 5 | 77 | 44.2 | 2.6 | 0/0/0 | `59479,87922,41604,54316` |
| 3 | `es-g6-c2[confirm]` | `1cf974646444` | **154.38** | 3/4 | 0 | 4/4 | 2 | 76 | 45.1 | 2.6 | 0/0/0 | `59479,87922,41604,54316` |
| 4 | `es-g5-c2[confirm]` | `ab05f0c00218` | **153.27** | 4/4 | 0 | 3/4 | 5 | 86 | 44.2 | 2.6 | 0/0/0 | `59479,87922,41604,54316` |
| 5 | `es-g4-c4[confirm]` | `2cbfb25b5f1a` | **147.57** | 4/4 | 2 | 3/4 | 5 | 79 | 43.8 | 2.5 | 0/0/0 | `59479,87922,41604,54316` |
| 6 | `es-g5-c1[confirm]` | `a65dd6f6fcdf` | **144.18** | 3/4 | 4 | 4/4 | 2 | 80 | 41.2 | 2.4 | 0/0/0 | `59479,87922,41604,54316` |
| 7 | `es-g3-c3[confirm]` | `a166206704f9` | **141.40** | 2/4 | 2 | 4/4 | 6 | 77 | 45.8 | 2.4 | 0/0/0 | `59479,87922,41604,54316` |
| 8 | `es-g3-c4[confirm]` | `d50db7c5b382` | **137.38** | 3/4 | 1 | 4/4 | 1 | 71 | 42.6 | 2.1 | 0/0/0 | `59479,87922,41604,54316` |
| 9 | `es-g1-c2[confirm]` | `1037d6e8f595` | **131.93** | 2/4 | 2 | 2/4 | 9 | 83 | 44.8 | 2.5 | 0/0/0 | `59479,87922,41604,54316` |
| 10 | `es-g1-c1[confirm]` | `4499dbe1bf81` | **129.69** | 3/4 | 2 | 2/4 | 3 | 74 | 44.4 | 2.4 | 0/0/0 | `59479,87922,41604,54316` |
| 11 | `es-g2-c4[confirm]` | `7f6e18be4dd8` | **129.21** | 3/4 | 1 | 2/4 | 5 | 74 | 42.1 | 2.3 | 0/0/0 | `59479,87922,41604,54316` |
| 12 | `es-g1-c4[confirm]` | `696ef97a7079` | **125.71** | 2/4 | 2 | 3/4 | 6 | 72 | 40.9 | 2.2 | 0/0/0 | `59479,87922,41604,54316` |
| 13 | `es-g4-c1[confirm]` | `0476e291bc63` | **123.49** | 2/4 | 2 | 3/4 | 6 | 82 | 40.4 | 2.2 | 0/0/0 | `59479,87922,41604,54316` |
| 14 | `es-g1-c3[confirm]` | `c3688176586e` | **123.28** | 2/4 | 3 | 3/4 | 3 | 72 | 43.8 | 2.3 | 0/0/0 | `59479,87922,41604,54316` |
| 15 | `baseline` | `0d30a1f112fd` | **104.92** | 1/4 | 1 | 2/4 | 5 | 71 | 41.8 | 2.2 | 0/0/0 | `59479,87922,41604,54316` |

## Best Parameter Diff vs Baseline
```text
homeBernal.priority: 4.08269 -> 4.39541
endgame.priority: 0.613609 -> 0.248148
handHygiene.priority: 0.141522 -> 0.152362
aquas.priority: 0.14581 -> 0.156979
dirtside.priority: 1.31229 -> 1.41281
dirtside.stageValue.card: 2.07723 -> 1.67597
dirtside.stageValue.built: 2.07723 -> 1.67597
dirtside.stageValue.supported: 2.07723 -> 0.570378
dirtside.stageValue.aboard: 1.94305 -> 1.56771
dirtside.stageValue.atAnchorage: 1.97906 -> 1.59677
dirtside.stageValue.anchored: 2.22156 -> 3.60398
dirtside.stageValue.promoted: 2.37397 -> 4.05853
homeLab.minYearsLeft: 14 -> 6
homeLab.maxTripTurns: 6 -> 10
homeLab.promoValue: 5.39956 -> 2.83885
homeLab.homeYearValue: 0.15 -> 0.130053
homeLab.stayBias: 0 -> 3.89364
homeLab.minGain: -0.705359 -> -0.738873
homeLab.rocketTurnCost: 0.6 -> 0.721525
futures.priority: 0.291621 -> 0.313958
glitchRepair.priority: 0.437431 -> 0.470936
stuckShip.priority: 0.566088 -> 0.609447
colonies.priority: 0.583242 -> 0.627915
colonies.prospectorPerYear: 0.110644 -> 0.0455648
factoryNetwork.priority: 2.27464 -> 1.59473
factoryNetwork.duplicateTypePenalty: 2.50931 -> 0.842687
crewHome.priority: 0.291621 -> 0.313958
goodRocket.cruisePriority: 1.31229 -> 1.41281
goodRocket.landerPriority: 1.31229 -> 1.41281
goodRocket.strongPriority: 1.43436 -> 0.966967
goodRocket.pickupPriority: 2.87861 -> 3.38655
freighter.priority: 0.174018 -> 0.143301
elevator.priority: 0.291621 -> 0.313958
powersatGoal.priority: 0.874863 -> 0.941873
gwRocket.priority: 1.7716 -> 1.98537
gwRocket.holdYears: 11 -> 9
promotions.priority: 0.20977 -> 0.139713
promotions.twValue: 10 -> 10.3302
```
