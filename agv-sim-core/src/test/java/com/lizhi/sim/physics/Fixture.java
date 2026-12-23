package com.lizhi.sim.physics;

import com.lizhi.sim.config.Distribution;
import com.lizhi.sim.model.Carrier;
import com.lizhi.sim.model.HandoverBuffer;
import com.lizhi.sim.model.Lift;
import com.lizhi.sim.model.LoopTrack;
import com.lizhi.sim.model.Material;
import com.lizhi.sim.model.RailCar;
import com.lizhi.sim.model.RailStation;
import com.lizhi.sim.model.RailStop;

import java.util.*;

/** physics 单测夹具：只有天轨、升降机、缓冲的最小事件循环，便于指定每个动作的时刻。 */
final class Fixture implements PhysicsEvents {
    static final double C = 448, V = 1, DT = 0.5, D = 3;

    private record Event(double at, long seq, Runnable action) {
    }

    private final PriorityQueue<Event> queue = new PriorityQueue<>(
            Comparator.comparingDouble(Event::at).thenComparingLong(Event::seq));
    private long seq;
    double now;
    final BufferRules buffers = new BufferRules();
    final LiftService lifts = new LiftService(buffers, this, new SplittableRandom(1));
    RailMotion rail;
    /** 每次推进后调用，用来逐步断言。 */
    final List<Runnable> afterStep = new ArrayList<>();
    final List<Double> dwellDoneAt = new ArrayList<>();
    final List<Double> liftDoneAt = new ArrayList<>();

    void rail(RailCar... cars) {
        rail = new RailMotion(new LoopTrack(C, V, D, List.of()), List.of(cars), buffers, this, new SplittableRandom(1));
    }

    void at(double time, Runnable action) {
        queue.add(new Event(time, seq++, action));
    }

    @Override
    public void dwellDone(double at, RailCar car) {
        at(at, () -> {
            dwellDoneAt.add(now);
            rail.onDwellDone(car, now);
        });
    }

    @Override
    public void liftTransferDone(double at, Lift lift) {
        at(at, () -> {
            liftDoneAt.add(now);
            lifts.onTransferDone(lift, now);
        });
    }

    /** 与说明第二节的 runUntil 一致：先推进运动，再置时钟，再处理到期事件。 */
    void runUntil(double end) {
        fireDue();
        while (now < end) {
            double next = Math.min(end, now + DT);
            if (!queue.isEmpty()) {
                next = Math.min(next, queue.peek().at);
            }
            if (rail != null && next > now) {
                rail.step(now, next - now);
            }
            now = next;
            afterStep.forEach(Runnable::run);
            fireDue();
        }
    }

    private void fireDue() {
        while (!queue.isEmpty() && queue.peek().at <= now) {
            queue.poll().action.run();
        }
    }

    static Carrier box(String id) {
        return new Carrier(id, Material.BAOFU_LIAO, "test");
    }

    static HandoverBuffer buffer(String id, int capacity) {
        return new HandoverBuffer(id, "HZ2", 2, HandoverBuffer.Kind.LIFT_DOOR, capacity);
    }

    static RailStation station(String id, double s, HandoverBuffer buffer, double dwell) {
        return new RailStation(id, "HZ2", s, buffer, Distribution.constant(dwell), Distribution.constant(dwell));
    }

    static Lift lift(String id, int capacity, double tau) {
        return new Lift(id, "HZ2", Distribution.constant(tau), capacity);
    }

    /** 只停靠、不装卸。 */
    static RailCar pauseAt(RailCar car, double stationS, double dwell) {
        car.chain().add(new RailStop(station("S-" + stationS, stationS, null, dwell), RailStop.Action.PAUSE, null));
        return car;
    }
}
