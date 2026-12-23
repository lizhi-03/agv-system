package com.lizhi.sim.metrics;

import com.lizhi.sim.engine.SimWorld;
import com.lizhi.sim.model.Agv;
import com.lizhi.sim.model.ChangeoverJob;
import com.lizhi.sim.model.HandoverBuffer;
import com.lizhi.sim.model.Lift;
import com.lizhi.sim.model.RailCar;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 每步采样，结束时汇总。 */
public class MetricsCollector {

    private final double warmup;
    private double observed;
    private double railBusy;
    private double railDistance;
    private double railEmpty;
    private double agvBusy;
    private long agvMoves;
    private long agvEmptyMoves;
    private final Map<String, Double> liftBusy = new HashMap<>();
    private final Map<String, Double> lastS = new HashMap<>();
    private final Map<String, Integer> lastCell = new HashMap<>();
    private int bufferPeak;
    private int breakdowns;
    private int collisions;

    public MetricsCollector(double warmup) {
        this.warmup = warmup;
    }

    public void countCollision() {
        collisions++;
    }

    public void countBreakdown() {
        breakdowns++;
    }

    /** 在时刻 now、推进 dt 之后采样。 */
    public void sample(double now, double dt, SimWorld world) {
        boolean count = now > warmup;
        if (count) {
            observed += dt;
        }
        for (RailCar c : world.railCars()) {
            Double before = lastS.put(c.id(), c.s());
            if (count && before != null) {
                double moved = world.track().distance(before, c.s());
                railDistance += moved;
                railEmpty += c.load() == null ? moved : 0;
                railBusy += c.chain().isEmpty() ? 0 : dt;
            }
        }
        for (SimWorld.Floor f : world.floors().values()) {
            for (Agv a : f.agvs()) {
                Integer before = lastCell.put(a.id(), a.cell());
                if (count && before != null) {
                    if (before != a.cell()) {
                        agvMoves++;
                        agvEmptyMoves += a.load() == null ? 1 : 0;
                    }
                    agvBusy += a.mission() == null ? 0 : dt;
                }
            }
        }
        if (count) {
            for (Lift l : world.lifts().values()) {
                liftBusy.merge(l.id(), l.inTransit().isEmpty() ? 0 : dt, Double::sum);
            }
        }
        for (HandoverBuffer b : world.buffers().values()) {
            bufferPeak = Math.max(bufferPeak, b.slots().size());
        }
    }

    public RunResult summarize(SimWorld world, int waiting) {
        List<ChangeoverJob> jobs = world.jobs();
        List<ChangeoverJob> ready = jobs.stream().filter(ChangeoverJob::isReady).toList();
        List<ChangeoverJob> stopped = jobs.stream().filter(ChangeoverJob::isStopped).toList();
        double total = ready.stream().mapToDouble(ChangeoverJob::downtime).sum();
        int agvs = world.floors().values().stream().mapToInt(f -> f.agvs().size()).sum();
        double liftTotal = world.lifts().values().stream().mapToDouble(l -> liftBusy.getOrDefault(l.id(), 0.0)).sum();
        double liftMax = world.lifts().values().stream().mapToDouble(l -> liftBusy.getOrDefault(l.id(), 0.0)).max()
                .orElse(0);
        return new RunResult(jobs.size(),
                stopped.size(), ready.size(),
                total, ratio(total, ready.size()), ready.stream().mapToDouble(ChangeoverJob::downtime).max().orElse(0),
                ratio(stopped.stream().filter(ChangeoverJob::deliveredOnTime).count(), stopped.size()),
                (int) jobs.stream().flatMap(j -> j.transports().stream()).filter(t -> !Double.isNaN(t.release())).count(),
                (int) jobs.stream().flatMap(j -> j.transports().stream()).filter(t -> t.isDelivered()).count(),
                waiting,
                ratio(railBusy, observed * world.railCars().size()), ratio(railEmpty, railDistance),
                ratio(agvBusy, observed * agvs), ratio(agvEmptyMoves, agvMoves),
                ratio(liftTotal, observed * world.lifts().size()), ratio(liftMax, observed),
                bufferPeak, breakdowns, collisions);
    }

    private static double ratio(double a, double b) {
        return b == 0 ? 0 : a / b;
    }
}
