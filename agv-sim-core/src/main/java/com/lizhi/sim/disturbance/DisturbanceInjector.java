package com.lizhi.sim.disturbance;

import com.lizhi.sim.config.Scenario;
import com.lizhi.sim.engine.SimWorld;
import com.lizhi.sim.engine.Simulator;
import com.lizhi.sim.model.Agv;
import com.lizhi.sim.model.Lift;
import com.lizhi.sim.model.RailCar;
import com.lizhi.sim.workload.ChangeoverPlan;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * 按场景的 disturbance 段预先生成整次运行的扰动，与调度算法无关，不同算法面对同一组扰动。
 *
 * <ul>
 *   <li>故障：每台设备的正常运行时长和维修时长都服从指数分布，均值为 Mtbf、Mttr。</li>
 *   <li>插单：按泊松过程到达，从没有换批计划的机台里等概率抽取。</li>
 *   <li>预测更新：每隔 predictionUpdateInterval 更新一次 ŝ，误差随剩余时间线性缩小到 0。
 *       这是假设，拿到华智的滚动预测记录后应改成拟合结果。</li>
 * </ul>
 */
public final class DisturbanceInjector {

    private DisturbanceInjector() {
    }

    public static void inject(Simulator sim, List<ChangeoverPlan> plans, SplittableRandom random) {
        Scenario.Disturbance d = sim.scenario().disturbance();
        SimWorld world = sim.world();
        double horizon = sim.scenario().horizon();
        // 四路各自分流，开关其中一类不影响其他几类
        SplittableRandom railRandom = random.split();
        SplittableRandom agvRandom = random.split();
        SplittableRandom liftRandom = random.split();
        SplittableRandom insertRandom = random.split();

        breakdowns(sim, world.railCars().stream().map(RailCar::id).toList(), d.railCarMtbf(), d.railCarMttr(),
                horizon, railRandom);
        breakdowns(sim, world.floors().values().stream().flatMap(f -> f.agvs().stream()).map(Agv::id).toList(),
                d.agvMtbf(), d.agvMttr(), horizon, agvRandom);
        breakdowns(sim, world.lifts().values().stream().map(Lift::id).toList(), d.liftMtbf(), d.liftMttr(),
                horizon, liftRandom);
        List<ChangeoverPlan> inserted = inserts(sim, plans, d, horizon, insertRandom);
        if (d.predictionUpdateInterval() > 0) {
            for (int i = 0; i < plans.size(); i++) {
                predictionUpdates(sim, "J" + (i + 1), plans.get(i), d.predictionUpdateInterval());
            }
            for (int i = 0; i < inserted.size(); i++) {
                predictionUpdates(sim, "I" + (i + 1), inserted.get(i), d.predictionUpdateInterval());
            }
        }
    }

    private static void breakdowns(Simulator sim, List<String> devices, double mtbf, double mttr, double horizon,
                                   SplittableRandom random) {
        if (mtbf <= 0) {
            return;
        }
        for (String device : devices) {
            SplittableRandom own = random.split();
            double t = exponential(mtbf, own);
            while (t < horizon) {
                double duration = exponential(mttr, own);
                sim.injectBreakdown(device, t, duration);
                t += duration + exponential(mtbf, own);
            }
        }
    }

    private static List<ChangeoverPlan> inserts(Simulator sim, List<ChangeoverPlan> plans, Scenario.Disturbance d,
                                                double horizon, SplittableRandom random) {
        List<ChangeoverPlan> inserted = new ArrayList<>();
        if (d.insertRatePerHour() <= 0) {
            return inserted;
        }
        List<String> pool = new ArrayList<>(sim.world().machines().keySet());
        plans.forEach(p -> pool.remove(p.machine()));
        double mean = 3600 / d.insertRatePerHour();
        for (double t = exponential(mean, random); t < horizon; t += exponential(mean, random)) {
            if (pool.isEmpty()) {
                throw new IllegalStateException("没有可插单的机台了");
            }
            double predicted = t + d.insertLead();
            double actual = Math.max(t, predicted
                    + sim.scenario().workload().stopPredictionError().sample(random));
            ChangeoverPlan p = new ChangeoverPlan(pool.remove(random.nextInt(pool.size())), t, predicted, actual);
            inserted.add(p);
            sim.injectJob("I" + inserted.size(), p);
        }
        return inserted;
    }

    private static void predictionUpdates(Simulator sim, String jobId, ChangeoverPlan p, double interval) {
        double span = p.actualStop() - p.announceTime();
        double error = p.predictedStop() - p.actualStop();
        for (double t = p.announceTime() + interval; t < p.actualStop(); t += interval) {
            sim.injectPredictionUpdate(jobId, t, p.actualStop() + error * (p.actualStop() - t) / span);
        }
    }

    private static double exponential(double mean, SplittableRandom random) {
        return -Math.log(1 - random.nextDouble()) * mean;
    }
}
