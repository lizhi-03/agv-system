package com.lizhi.sim.physics;

import com.lizhi.sim.model.LoopTrack;
import com.lizhi.sim.model.RailCar;
import com.lizhi.sim.model.RailStop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.SplittableRandom;

/**
 * 天轨跟驰：单向回环，小车沿 s 增大方向行驶，不能超车。
 *
 * <p>每步先用全部小车的步首位置算出新位置，再一起写回，结果与遍历顺序无关，车距始终不小于 d。
 */
public class RailMotion {

    private static final double EPS = 1e-9;

    private final double length;
    private final double speed;
    private final double followDist;
    private final BufferRules buffers;
    private final PhysicsEvents events;
    private final SplittableRandom random;
    /** 按初始 s 从小到大；i 的前车是 i + 1，末尾的前车是第 0 台。此后环序不变。 */
    private final List<RailCar> ring;

    public RailMotion(LoopTrack track, List<RailCar> cars, BufferRules buffers, PhysicsEvents events,
                      SplittableRandom random) {
        double length = track.length();
        double speed = track.speed();
        double followDist = track.followDist();
        if (length <= 0 || speed <= 0 || followDist < 0) {
            throw new IllegalArgumentException("天轨参数不合法");
        }
        this.length = length;
        this.speed = speed;
        this.followDist = followDist;
        this.buffers = buffers;
        this.events = events;
        this.random = random;
        this.ring = new ArrayList<>(cars);
        for (RailCar car : ring) {
            if (car.s() < 0 || car.s() >= length) {
                throw new IllegalArgumentException("小车 " + car.id() + " 的 s 不在 [0, C)：" + car.s());
            }
        }
        this.ring.sort(Comparator.comparingDouble(RailCar::s));
        checkInvariant();
    }

    /**
     * 从 now 推进 dt。
     * 没有任务的车照样巡行；DWELLING 的车（包括等缓冲的车）不动。
     */
    public void step(double now, double dt) {
        int n = ring.size();
        double[] s0 = new double[n];
        for (int i = 0; i < n; i++) {
            s0[i] = ring.get(i).s();
        }
        for (int i = 0; i < n; i++) {
            RailCar car = ring.get(i);
            if (car.broken() || car.state() == RailCar.State.DWELLING) {
                continue;
            }
            RailStop stop = car.chain().peekFirst();
            double toStop = stop == null ? Double.POSITIVE_INFINITY : distanceToStation(s0[i], stop.station().s());
            double cand = Math.min(speed * dt, toStop);
            double room = n == 1 ? Double.POSITIVE_INFINITY : gap(s0[i], s0[(i + 1) % n]) - followDist;
            double move = Math.max(0, Math.min(cand, room));

            if (stop != null && move >= toStop) {
                car.setS(stop.station().s());
                car.setState(RailCar.State.DWELLING);
                double arrival = now + toStop / speed;
                // 停靠比本步剩余时间还短时，事件不早于步末，避免时钟倒退
                car.setDoneAt(Math.max(arrival + dwell(stop), now + dt));
                events.dwellDone(car.doneAt(), car);
            } else {
                car.setS(wrap(s0[i] + move));
                car.setState(room < cand - EPS ? RailCar.State.BLOCKED : RailCar.State.MOVING);
            }
        }
        checkInvariant();
    }

    /** 处理 DwellDone：装货或卸货，成功后下一步起步；缓冲满（或货还没到）就停在站上等。 */
    public void onDwellDone(RailCar car, double now) {
        if (car.broken() || !(now >= car.doneAt())) {
            return; // 故障期间，或故障前排的旧事件；维修后会按推迟的时刻重排
        }
        car.setDoneAt(Double.NaN);
        RailStop stop = car.chain().peekFirst();
        if (car.state() != RailCar.State.DWELLING || stop == null) {
            throw new IllegalStateException("小车 " + car.id() + " 没有在停靠，却收到 DwellDone");
        }
        switch (stop.action()) {
            case PAUSE -> depart(car);
            case UNLOAD -> {
                if (car.load() == null) {
                    throw new IllegalStateException("小车 " + car.id() + " 空车卸货");
                }
                if (buffers.tryPut(stop.station().handover(), car.load(), (b, c, t) -> unloaded(car), now)) {
                    unloaded(car);
                }
            }
            case LOAD -> {
                if (car.load() != null) {
                    throw new IllegalStateException("小车 " + car.id() + " 容量为 1，车上已有载具车");
                }
                if (buffers.takeOrWait(stop.station().handover(), stop.carrier(),
                        (b, c, t) -> loaded(car, stop), now)) {
                    loaded(car, stop);
                }
            }
        }
    }

    /** 故障：停在原地，停靠计时暂停，后车排队。 */
    public void breakDown(RailCar car) {
        car.setBroken(true);
    }

    public void repair(RailCar car, double outage) {
        car.setBroken(false);
        if (!Double.isNaN(car.doneAt())) {
            car.setDoneAt(car.doneAt() + outage);
            events.dwellDone(car.doneAt(), car);
        }
    }

    /** 相邻车距 ≥ d，且环序不变（一圈车距之和恰为 C；发生超车会变成 2C 或更多）。 */
    public void checkInvariant() {
        int n = ring.size();
        if (n < 2) {
            return;
        }
        double sum = 0;
        for (int i = 0; i < n; i++) {
            RailCar car = ring.get(i);
            RailCar front = ring.get((i + 1) % n);
            double g = gap(car.s(), front.s());
            if (g < followDist - EPS) {
                throw new IllegalStateException("RAIL_GAP：" + car.id() + " 与前车 " + front.id() + " 相距 " + g
                        + " m，小于 " + followDist + " m");
            }
            sum += g;
        }
        if (Math.abs(sum - length) > 1e-6) {
            throw new IllegalStateException("RAIL_OVERTAKE：环序改变，车距之和 " + sum);
        }
    }

    private double dwell(RailStop stop) {
        return (stop.action() == RailStop.Action.UNLOAD ? stop.station().dwellUnload() : stop.station().dwellLoad())
                .sampleDuration(random);
    }

    private void unloaded(RailCar car) {
        car.setLoad(null);
        depart(car);
    }

    private void loaded(RailCar car, RailStop stop) {
        car.setLoad(stop.carrier());
        depart(car);
    }

    private void depart(RailCar car) {
        car.chain().removeFirst();
        car.setState(RailCar.State.MOVING);
    }

    /** 前车展开后减本车位置。 */
    private double gap(double s, double front) {
        return front < s ? front + length - s : front - s;
    }

    /** 到站距离；浮点误差造成的“刚过站一点点”按已在站上算，不再多跑一圈。 */
    private double distanceToStation(double s, double station) {
        double d = gap(s, station);
        return d > length - EPS ? 0 : d;
    }

    private double wrap(double s) {
        return s >= length ? s - length : s;
    }
}
