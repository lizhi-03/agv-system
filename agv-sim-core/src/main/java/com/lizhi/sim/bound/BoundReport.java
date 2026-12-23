package com.lizhi.sim.bound;

import com.lizhi.sim.engine.Simulator;
import com.lizhi.sim.model.ChangeoverJob;
import com.lizhi.sim.model.Transport;

import java.util.List;

/**
 * 实测结果与上下界的比较，速率单位为次换批/小时。
 *
 * @param measuredRate    预热期后送达的搬运数 / 14 / 小时数。需求低于能力时它反映需求，不是能力
 * @param throughputRatio 实测 / 定理 3.2 上界
 * @param agvApproxRatio  实测 / 命题 3.3 近似
 * @param gapToLb         （完成时间 − 下界）/ 下界，对 14 次搬运全部送完的作业取平均；没有则为 0
 */
public record BoundReport(double maxRate, String bottleneck, double agvRate, double railFleetRate,
                          double measuredRate, double throughputRatio, double agvApproxRatio, double gapToLb) {

    /** 在仿真跑到 sim.now() 之后调用。 */
    public static BoundReport of(Simulator sim) {
        QueueingBound b = new QueueingBound(sim.scenario(), sim.world());
        double warmup = sim.scenario().warmup();
        double hours = (sim.now() - warmup) / 3600;
        List<ChangeoverJob> jobs = sim.world().jobs();
        long delivered = jobs.stream().flatMap(j -> j.transports().stream())
                .filter(t -> t.isDelivered() && t.delivered() > warmup).count();
        double rate = hours > 0 ? delivered / 14.0 / hours : 0;
        double gap = jobs.stream().filter(j -> j.transports().stream().allMatch(Transport::isDelivered))
                .mapToDouble(j -> completionTime(j) / b.completionLowerBound(j) - 1).average().orElse(0);
        return new BoundReport(b.maxRate(), b.bottleneck(), b.agvRate(), b.railFleetRate(), rate,
                rate / b.maxRate(), rate / b.agvRate(), gap);
    }

    static double completionTime(ChangeoverJob job) {
        return job.transports().stream().mapToDouble(Transport::delivered).max().orElseThrow() - job.announceTime();
    }
}
