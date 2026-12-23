# agv-sim-core

仿真内核，纯 Java 17，不依赖 Spring，不读写数据库。对应开发文档 v3 第 1 章。

```bash
mvn -pl agv-sim-core test                         # 单测
mvn -q -pl agv-sim-core compile dependency:build-classpath -Dmdep.outputFile=cp.txt
java -cp agv-sim-core/target/classes:$(cat cp.txt) com.lizhi.sim.engine.ScenarioRunner data/scenarios/base.json data/maps 1
```

Windows 上 classpath 的分隔符用 `;`。最后一个参数是随机种子，可省略。

| 包 | 内容 |
| --- | --- |
| `config` | 场景 JSON、分布、楼层地图读取 |
| `model` | 领域对象、7 段分段规则 `TransportSplitter` |
| `physics` | 天轨跟驰、升降机 FIFO、接驳缓冲、AGV 移动、碰撞校验 |
| `workload` | 随机换批、CSV 回放、生成 14 次搬运 |
| `engine` | 事件队列、`Simulator` |
| `alg` | 基线：`FcfsDispatcher`、`PrioritizedPlanner` |
| `disturbance` | 故障、插单、预测更新的随机注入；单次注入用 `Simulator.inject…` |
| `bound` | 换批能力上界、AGV 层近似、单次换批完成时间下界 |
| `metrics` | 停机、利用率、空驶率、碰撞次数 |

`disturbance` 各项默认为 0。开启故障要同时给平均维修时长，例如 `"agvMtbf": 7200, "agvMttr": 300`；开启插单要给 `insertLead`；`predictionUpdateInterval` 为预测更新间隔。单位都是秒。

还没有的：升降机预约表、`agv-experiment` 批量实验。
