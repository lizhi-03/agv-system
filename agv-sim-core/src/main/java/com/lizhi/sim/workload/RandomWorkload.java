package com.lizhi.sim.workload;

import com.lizhi.sim.config.Scenario;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/** 随机换批：预告按泊松过程到达，机台等概率抽取，同一次运行里一台机台最多换批一次。 */
public final class RandomWorkload {

    private RandomWorkload() {
    }

    public static List<ChangeoverPlan> generate(Scenario.Workload w, double horizon, List<String> machines,
                                                SplittableRandom random) {
        List<ChangeoverPlan> plans = new ArrayList<>();
        List<String> pool = new ArrayList<>(machines);
        if (w.changeoverRatePerHour() <= 0) {
            return plans;
        }
        double t = 0;
        while (true) {
            t += -Math.log(1 - random.nextDouble()) * 3600 / w.changeoverRatePerHour();
            if (t >= horizon) {
                return plans;
            }
            if (pool.isEmpty()) {
                throw new IllegalStateException("换批次数超过机台数 " + machines.size());
            }
            String machine = pool.remove(random.nextInt(pool.size()));
            double predicted = t + w.announceLead();
            double actual = Math.max(t, predicted + w.stopPredictionError().sample(random));
            plans.add(new ChangeoverPlan(machine, t, predicted, actual));
        }
    }
}
