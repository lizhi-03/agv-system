package com.lizhi.sim.bound;

import com.lizhi.sim.alg.PrioritizedPlanner;
import com.lizhi.sim.config.Scenario;
import com.lizhi.sim.engine.SimWorld;
import com.lizhi.sim.model.ChangeoverJob;
import com.lizhi.sim.model.Location;
import com.lizhi.sim.model.LoopTrack;
import com.lizhi.sim.model.Material;
import com.lizhi.sim.model.Segment;
import com.lizhi.sim.model.Transport;
import com.lizhi.sim.workload.ChangeoverPlan;
import com.lizhi.sim.workload.JobFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 换批能力上界和单次换批完成时间下界。假设各机台换批频率相同（与 RandomWorkload 一致），服务时间取均值。
 *
 * <ul>
 *   <li>定理 3.2：固定服务时间资源 r 的能力 c_r / (E[S_r]·n_r)，n_r 为一次换批平均要用 r 几次。
 *       r 取升降机、天轨站（同时只停一台小车）、接驳点和升降机口（同时只停一台 AGV）。</li>
 *   <li>命题 3.3：AGV 层乐观近似，每段服务时间 = 最短路 / 速度 + 装卸，不计空驶和拥堵，不是严格上界。</li>
 *   <li>天轨车队：每段至少占用一台小车“载货行驶 + 装 + 卸”这么久，不计空驶和排队。文档的资源表里没有这一项，
 *       单独给出，不并入 {@link #maxRate()}。</li>
 * </ul>
 */
public class QueueingBound {

    private final Scenario scenario;
    private final SimWorld world;
    private final JobFactory jobs;
    private final double railDwell;
    private final double loadUnload;
    private final double liftTime;
    private final Map<String, Double> resourceRates = new LinkedHashMap<>();
    private final Map<String, Double> agvRates = new LinkedHashMap<>();
    private double railFleetRate;

    public QueueingBound(Scenario scenario, SimWorld world) {
        this.scenario = scenario;
        this.world = world;
        this.jobs = new JobFactory(world);
        this.railDwell = scenario.rail().dwell().mean();
        this.loadUnload = scenario.floors().loadUnload().mean();
        this.liftTime = scenario.lifts().transferTime().mean();
        compute();
    }

    /** 资源 → 每小时最多支持几次换批。 */
    public Map<String, Double> resourceRates() { return resourceRates; }

    /** 定理 3.2 的 μ_max（次/小时）。 */
    public double maxRate() { return min(resourceRates); }

    /** 限制 μ_max 的资源。 */
    public String bottleneck() {
        return resourceRates.entrySet().stream().min(Map.Entry.comparingByValue()).orElseThrow().getKey();
    }

    /** 命题 3.3 的近似能力（次/小时），取各层最小。 */
    public double agvRate() { return min(agvRates); }

    public Map<String, Double> agvRates() { return agvRates; }

    /** 天轨车队能力上界（次/小时）。 */
    public double railFleetRate() { return railFleetRate; }

    private void compute() {
        Map<String, Double> busy = new LinkedHashMap<>();
        Map<String, Double> agvBusy = new LinkedHashMap<>();
        double[] railBusy = {0};
        double speed = scenario.floors().agvSpeedCellsPerSec();
        Map<String, PrioritizedPlanner> planners = new LinkedHashMap<>();
        world.floors().forEach((id, f) -> planners.put(id, new PrioritizedPlanner(f.map(), f.agvs())));
        int machines = world.machines().size();
        for (String machine : world.machines().keySet()) {
            for (Transport t : jobs.create("bound", new ChangeoverPlan(machine, 0, 0, 0)).transports()) {
                for (Segment s : t.segments()) {
                    switch (s.type()) {
                        case FLOOR -> {
                            String map = s.from().mapId();
                            // 距离表按终点缓存；以取送点一端为终点，避免给每个工位各存一张表
                            boolean toMachine = s.to().kind() == Location.Kind.WORKSTATION;
                            int d = planners.get(map).distance(toMachine ? s.to().cell() : s.from().cell(),
                                    toMachine ? s.from().cell() : s.to().cell());
                            agvBusy.merge(map, d / speed + 2 * loadUnload, Double::sum);
                            addStop(busy, s.from());
                            addStop(busy, s.to());
                        }
                        case LIFT -> busy.merge("L-" + s.from().workshop(),
                                liftTime / scenario.lifts().capacity(), Double::sum);
                        case RAIL -> {
                            LoopTrack track = world.track();
                            var a = track.stationOf(s.from().workshop());
                            var b = track.stationOf(s.to().workshop());
                            busy.merge(a.id(), railDwell, Double::sum);
                            busy.merge(b.id(), railDwell, Double::sum);
                            railBusy[0] += track.distance(a.s(), b.s()) / track.speed() + 2 * railDwell;
                        }
                    }
                }
            }
        }
        busy.forEach((r, sum) -> resourceRates.put(r, 3600 * machines / sum));
        agvBusy.forEach((m, sum) -> agvRates.put(m, 3600 * world.floors().get(m).agvs().size() * machines / sum));
        railFleetRate = 3600 * world.railCars().size() * machines / railBusy[0];
    }

    private void addStop(Map<String, Double> busy, Location loc) {
        if (loc.kind() != Location.Kind.WORKSTATION) {
            busy.merge((loc.kind() == Location.Kind.LIFT_DOOR ? "U-" : "H-") + loc.mapId(), loadUnload, Double::sum);
        }
    }

    /**
     * 单次换批完成时间（预告到 14 次搬运全部送完）的确定性下界，按服务时间均值算，取以下几项的最大值：
     * <ol>
     *   <li>天轨：空载具车从 HZ1 送来、包覆纱再送回 HZ1，两段首尾相接，正好一圈，加起点站一装一卸。
     *       HZ1 自己的机台没有这两段，改用往返 HZ2 的两段中较长的一段。</li>
     *   <li>每部升降机的转运只能一趟趟做。</li>
     *   <li>14 次搬运都要在同一个机台工位装或卸一次。</li>
     *   <li>包覆纱最早在实际停机 + doffTime 才能运走，再加天轨和升降机的运送时间。</li>
     * </ol>
     */
    public double completionLowerBound(ChangeoverJob job) {
        LoopTrack track = world.track();
        double rail = 0;
        double yarnReturn = 0;
        Map<String, Integer> liftUses = new LinkedHashMap<>();
        for (Transport t : job.transports()) {
            for (Segment s : t.segments()) {
                if (s.type() == Segment.Type.LIFT) {
                    liftUses.merge(s.from().workshop(), 1, Integer::sum);
                }
            }
            double time = railAndLift(t, track);
            if (t.material() == Material.BAOFU_SHA) {
                yarnReturn = Math.max(yarnReturn, time);
            }
        }
        String own = job.machine().workstation().workshop();
        String yarnDepot = world.depot(Material.BAOFU_SHA).workshop();
        if (!own.equals(yarnDepot)) {
            rail = track.length() / track.speed() + 2 * railDwell;
        } else {
            for (Transport t : job.transports()) {
                for (Segment s : t.segments()) {
                    if (s.type() == Segment.Type.RAIL) {
                        rail = Math.max(rail, railTime(s, track));
                    }
                }
            }
        }
        double lift = liftUses.values().stream()
                .mapToDouble(n -> Math.ceil((double) n / scenario.lifts().capacity()) * liftTime).max().orElse(0);
        double workstation = job.transports().size() * loadUnload;
        double afterStop = job.actualStop() - job.announceTime() + scenario.workload().doffTime() + yarnReturn;
        return List.of(rail, lift, workstation, afterStop).stream().mapToDouble(Double::doubleValue).max().orElseThrow();
    }

    private double railAndLift(Transport t, LoopTrack track) {
        double time = 0;
        for (Segment s : t.segments()) {
            time += switch (s.type()) {
                case FLOOR -> 0;
                case LIFT -> liftTime;
                case RAIL -> railTime(s, track);
            };
        }
        return time;
    }

    private double railTime(Segment s, LoopTrack track) {
        return track.distance(track.stationOf(s.from().workshop()).s(), track.stationOf(s.to().workshop()).s())
                / track.speed() + 2 * railDwell;
    }

    private static double min(Map<String, Double> rates) {
        return rates.values().stream().mapToDouble(Double::doubleValue).min().orElse(Double.POSITIVE_INFINITY);
    }
}
