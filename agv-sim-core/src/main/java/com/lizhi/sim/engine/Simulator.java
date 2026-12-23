package com.lizhi.sim.engine;

import com.lizhi.sim.alg.Dispatcher;
import com.lizhi.sim.alg.PrioritizedPlanner;
import com.lizhi.sim.config.Scenario;
import com.lizhi.sim.engine.EventQueue.Event;
import com.lizhi.sim.engine.EventQueue.Type;
import com.lizhi.sim.disturbance.DisturbanceInjector;
import com.lizhi.sim.metrics.MetricsCollector;
import com.lizhi.sim.metrics.RunResult;
import com.lizhi.sim.model.Agv;
import com.lizhi.sim.model.Carrier;
import com.lizhi.sim.model.ChangeoverJob;
import com.lizhi.sim.model.FloorMap;
import com.lizhi.sim.model.HandoverBuffer;
import com.lizhi.sim.model.Lift;
import com.lizhi.sim.model.LiftRequest;
import com.lizhi.sim.model.Location;
import com.lizhi.sim.model.Machine;
import com.lizhi.sim.model.Material;
import com.lizhi.sim.model.RailCar;
import com.lizhi.sim.model.Segment;
import com.lizhi.sim.model.Transport;
import com.lizhi.sim.physics.AgvMotion;
import com.lizhi.sim.physics.BufferRules;
import com.lizhi.sim.physics.CollisionValidator;
import com.lizhi.sim.physics.LiftService;
import com.lizhi.sim.physics.PhysicsEvents;
import com.lizhi.sim.physics.RailMotion;
import com.lizhi.sim.workload.ChangeoverPlan;
import com.lizhi.sim.workload.JobFactory;
import com.lizhi.sim.workload.RandomWorkload;
import com.lizhi.sim.workload.ReplayWorkload;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * 混合推进的仿真引擎：运动用固定步长，离散动作用事件队列。一次运行用一个实例。
 *
 * <p>搬运按段接力：段的起点有货后进入对应设备的等待队列，由 {@link Dispatcher} 派工；载具车放进下一个缓冲或
 * 送到终点后推进到下一段。去缓冲的 AGV 段和升降机段要先预留格子才出发；天轨段不预留，到站放不下就停站等。
 */
public class Simulator {

    private final Scenario scenario;
    private final SimWorld world;
    private final Dispatcher dispatcher;
    private final EventQueue events = new EventQueue();
    private final MetricsCollector metrics;
    private final BufferRules buffers = new BufferRules();
    private final LiftService liftService;
    private final RailMotion railMotion;
    private final AgvMotion agvMotion;
    private final CollisionValidator validator;
    private final JobFactory jobFactory;
    private final SplittableRandom agvRandom;
    private final Map<String, PrioritizedPlanner> planners = new LinkedHashMap<>();

    private final Map<String, List<Transport>> waitingForAgv = new LinkedHashMap<>();
    private final Map<String, List<Transport>> waitingForLift = new LinkedHashMap<>();
    private final List<Transport> waitingForRail = new ArrayList<>();
    /** 在途载具车 → 搬运。只按键查。 */
    private final Map<String, Transport> transports = new HashMap<>();
    private final Map<String, Map<String, Integer>> lastCells = new HashMap<>();
    /** 地图编号 → 整层 AGV 停到哪个时刻（格时间）。 */
    private final Map<String, Integer> frozenUntil = new HashMap<>();
    private final List<String> eventLog = new ArrayList<>();

    private double now;
    private double nextReplan;
    private boolean changed = true;

    public Simulator(Scenario scenario, Map<String, FloorMap> maps, Dispatcher dispatcher, Path baseDir)
            throws IOException {
        this.scenario = scenario;
        this.world = new SimWorld(scenario, maps);
        this.dispatcher = dispatcher;
        this.metrics = new MetricsCollector(scenario.warmup());
        // 按模块分流；顺序不能改，否则同一种子的结果会变
        SplittableRandom root = new SplittableRandom(scenario.seed());
        SplittableRandom workloadRandom = root.split();
        SplittableRandom railRandom = root.split();
        SplittableRandom liftRandom = root.split();
        this.agvRandom = root.split();
        SplittableRandom disturbanceRandom = root.split();

        PhysicsEvents physicsEvents = new PhysicsEvents() {
            @Override
            public void dwellDone(double at, RailCar car) {
                events.add(at, Type.DwellDone, car.id(), () -> railMotionDwellDone(car));
            }

            @Override
            public void liftTransferDone(double at, Lift lift) {
                events.add(at, Type.LiftTransferDone, lift.id(), () -> liftService().onTransferDone(lift, now));
            }
        };
        this.liftService = new LiftService(buffers, physicsEvents, liftRandom);
        this.railMotion = new RailMotion(world.track(), world.railCars(), buffers, physicsEvents, railRandom);
        this.agvMotion = new AgvMotion(scenario.floors().agvSpeedCellsPerSec());
        this.validator = new CollisionValidator(metrics::countCollision);
        this.jobFactory = new JobFactory(world);
        buffers.setListener(new BufferRules.Listener() {
            @Override
            public void placed(HandoverBuffer buffer, Carrier carrier, double t) {
                arrived(transports.get(carrier.id()));
            }

            @Override
            public void taken(HandoverBuffer buffer, Carrier carrier, double t) {
                changed = true;
            }
        });
        world.floors().forEach((id, f) -> {
            planners.put(id, new PrioritizedPlanner(f.map(), f.agvs()));
            waitingForAgv.put(id, new ArrayList<>());
        });
        world.lifts().keySet().forEach(w -> waitingForLift.put(w, new ArrayList<>()));

        List<ChangeoverPlan> plans = switch (scenario.workload().mode()) {
            case "random" -> RandomWorkload.generate(scenario.workload(), scenario.horizon(),
                    List.copyOf(world.machines().keySet()), workloadRandom);
            case "replay" -> ReplayWorkload.read(baseDir.resolve(scenario.workload().replayFile()));
            default -> throw new IllegalArgumentException("workload.mode 只支持 random、replay");
        };
        for (int i = 0; i < plans.size(); i++) {
            injectJob("J" + (i + 1), plans.get(i));
        }
        DisturbanceInjector.inject(this, plans, disturbanceRandom);
    }

    public RunResult run() {
        runUntil(scenario.horizon());
        return result();
    }

    public void runUntil(double tEnd) {
        while (now < tEnd) {
            double next = Math.min(tEnd, Math.min(now + scenario.dt(), events.peekTime()));
            double dt = next - now;
            if (dt > 0) {
                railMotion.step(now, dt);
            }
            now = next;
            moveAgvs();
            while (events.peekTime() <= now) {
                Event e = events.poll();
                eventLog.add(e.time() + " " + e.type() + " " + e.subject());
                e.handler().run();
                changed = true;
            }
            if (changed || now >= nextReplan) {
                changed = false;
                dispatcher.dispatch(this);
                while (nextReplan <= now) {
                    nextReplan += scenario.replanPeriod();
                }
            }
            metrics.sample(now, dt, world);
        }
    }

    // ---- 派工用的接口 ----

    public double now() { return now; }

    public SimWorld world() { return world; }

    public PrioritizedPlanner planner(String mapId) { return planners.get(mapId); }

    /** 某层等 AGV 的搬运，按到达先后。 */
    public List<Transport> waitingForAgv(String mapId) { return waitingForAgv.get(mapId); }

    public List<Transport> waitingForLift(String workshop) { return waitingForLift.get(workshop); }

    public List<Transport> waitingForRail() { return waitingForRail; }

    /** 当前段的终点现在能不能进：工位总能进，缓冲要能预留到格子。只问，不占。 */
    public boolean canEnterNext(Transport t) {
        Location to = t.segment().to();
        return to.kind() == Location.Kind.WORKSTATION
                || buffers.canReserve(world.bufferAt(to), t.headsOutbound());
    }

    /** 让 AGV 执行 t 的当前楼层段。规划失败返回 false，AGV 保持原计划。 */
    public boolean startAgv(Agv agv, Transport t) {
        Segment seg = t.segment();
        double speed = scenario.floors().agvSpeedCellsPerSec();
        if (Math.ceil(now * speed - 1e-9) < frozenUntil.getOrDefault(seg.from().mapId(), 0)) {
            return false;
        }
        // 装卸时长在规划时抽样并当作已知；执行中的偏差由第 6 章的 AdgExecutor 处理
        int load = ticks(speed);
        int unload = ticks(speed);
        PrioritizedPlanner.Plan plan = planners.get(seg.from().mapId())
                .plan(agv, now * speed, seg.from().cell(), load, seg.to().cell(), unload);
        if (plan == null) {
            return false;
        }
        if (seg.to().kind() != Location.Kind.WORKSTATION
                && !buffers.tryReserve(world.bufferAt(seg.to()), t.carrier(), t.headsOutbound())) {
            throw new IllegalStateException("派工前应先用 canEnterNext 确认有格子：" + t.id());
        }
        agv.setPath(plan.path());
        agv.setMission(t);
        agv.setLoadedAt(plan.loaded() / speed);
        agv.setUnloadedAt(plan.unloaded() / speed);
        scheduleLoaded(agv);
        scheduleUnloaded(agv);
        return true;
    }

    /** 故障顺延后旧事件仍在队列里，触发时刻早于应结束时刻，直接忽略。 */
    private void scheduleLoaded(Agv agv) {
        events.add(agv.loadedAt(), Type.DwellDone, agv.id(), () -> {
            if (now >= agv.loadedAt()) {
                agv.setLoadedAt(Double.NaN);
                agvLoaded(agv, agv.mission());
            }
        });
    }

    private void scheduleUnloaded(Agv agv) {
        events.add(agv.unloadedAt(), Type.DwellDone, agv.id(), () -> {
            if (now >= agv.unloadedAt()) {
                agv.setUnloadedAt(Double.NaN);
                agvUnloaded(agv, agv.mission());
            }
        });
    }

    /** 预留目标层格子后向升降机发请求；没有格子返回 false。 */
    public boolean startLift(Transport t) {
        Segment seg = t.segment();
        HandoverBuffer to = world.bufferAt(seg.to());
        if (!buffers.tryReserve(to, t.carrier(), t.headsOutbound())) {
            return false;
        }
        liftService.request(world.lifts().get(seg.from().workshop()),
                new LiftRequest(t.carrier(), world.bufferAt(seg.from()), to), now);
        return true;
    }

    public void startRail(RailCar car, Transport t) {
        car.assign(t.carrier(), world.track().stationOf(t.segment().from().workshop()),
                world.track().stationOf(t.segment().to().workshop()));
    }

    // ---- 扰动 ----

    /** 加一次换批，计划里的预告时刻不能早于现在。 */
    public void injectJob(String jobId, ChangeoverPlan plan) {
        events.add(plan.announceTime(), Type.JobAnnounced, jobId, () -> announce(jobId, plan));
    }

    /**
     * 设备从 at 起故障 duration 秒。设备编号如 R1、L-HZ3、HZ3-1F-A1。
     *
     * <p>天轨小车停在原地，后车排队；升降机暂停转运。AGV 故障时整层 AGV 一起停、计划整体顺延，
     * 这样一定无碰撞，但偏保守，第 6 章的局部修复再改进。同一设备的多次故障不能重叠。
     */
    public void injectBreakdown(String device, double at, double duration) {
        Runnable breakDown;
        Runnable repair;
        RailCar car = world.railCars().stream().filter(c -> c.id().equals(device)).findFirst().orElse(null);
        Lift lift = world.lifts().values().stream().filter(l -> l.id().equals(device)).findFirst().orElse(null);
        SimWorld.Floor floor = world.floors().values().stream()
                .filter(f -> f.agvs().stream().anyMatch(a -> a.id().equals(device))).findFirst().orElse(null);
        if (car != null) {
            breakDown = () -> railMotion.breakDown(car);
            repair = () -> railMotion.repair(car, duration);
        } else if (lift != null) {
            breakDown = () -> liftService.breakDown(lift);
            repair = () -> liftService.repair(lift, duration, now);
        } else if (floor != null) {
            breakDown = () -> freeze(floor, now + duration);
            repair = () -> { };
        } else {
            throw new IllegalArgumentException("没有设备 " + device);
        }
        events.add(at, Type.Breakdown, device, () -> {
            metrics.countBreakdown();
            breakDown.run();
        });
        events.add(at + duration, Type.Repair, device, repair);
    }

    /** 在 at 时刻把作业的预计停机改成 newStop；作业已停机则不改。实际停机时刻不受影响。 */
    public void injectPredictionUpdate(String jobId, double at, double newStop) {
        events.add(at, Type.PredictionUpdate, jobId, () -> world.jobs().stream()
                .filter(j -> j.id().equals(jobId) && !j.isStopped())
                .forEach(j -> j.setPredictedStop(newStop)));
    }

    /** 整层 AGV 停到 until，未完成的动作整体顺延。 */
    private void freeze(SimWorld.Floor floor, double until) {
        double speed = scenario.floors().agvSpeedCellsPerSec();
        String mapId = floor.map().id();
        int from = (int) Math.floor(now * speed + 1e-9);
        int to = (int) Math.ceil(until * speed - 1e-9);
        int delay = to - Math.max(from, frozenUntil.getOrDefault(mapId, 0));
        if (delay <= 0) {
            return;
        }
        frozenUntil.put(mapId, to);
        for (Agv a : floor.agvs()) {
            if (a.path() != null) {
                a.setPath(a.path().delayedAfter(from, delay));
            }
            if (!Double.isNaN(a.loadedAt())) {
                a.setLoadedAt(a.loadedAt() + delay / speed);
                scheduleLoaded(a);
            }
            if (!Double.isNaN(a.unloadedAt())) {
                a.setUnloadedAt(a.unloadedAt() + delay / speed);
                scheduleUnloaded(a);
            }
        }
    }

    // ---- 结果 ----

    public Scenario scenario() { return scenario; }

    public RunResult result() {
        int waiting = waitingForRail.size()
                + waitingForAgv.values().stream().mapToInt(List::size).sum()
                + waitingForLift.values().stream().mapToInt(List::size).sum();
        return metrics.summarize(world, waiting);
    }

    /** 已处理的事件，“时刻 类型 对象”，用来核对可复现性。 */
    public List<String> eventLog() { return eventLog; }

    // ---- 事件处理 ----

    private LiftService liftService() { return liftService; }

    private void railMotionDwellDone(RailCar car) {
        railMotion.onDwellDone(car, now);
    }

    private void announce(String jobId, ChangeoverPlan plan) {
        ChangeoverJob job = jobFactory.create(jobId, plan);
        world.jobs().add(job);
        job.machine().setState(Machine.State.WAIT_CHANGEOVER);
        job.transports().forEach(t -> transports.put(t.id(), t));
        release(job, Material.BAOFU_LIAO);
        release(job, Material.KONG_ZAIJU);
        events.add(plan.actualStop(), Type.MachineStop, job.machine().id(), () -> machineStopped(job));
    }

    private void machineStopped(ChangeoverJob job) {
        job.markStopped();
        job.machine().setState(Machine.State.STOPPED);
        events.add(now + scenario.workload().doffTime(), Type.UnloadDone, job.id(), () -> {
            job.markDoffed();
            release(job, Material.KONG_GUAN);
            advanceJob(job);
        });
    }

    /** 落纱完成或有物料送达后，看能不能释放包覆纱、能不能开机。 */
    private void advanceJob(ChangeoverJob job) {
        if (job.tryReleaseYarn()) {
            release(job, Material.BAOFU_SHA);
        }
        if (job.tryReady(now)) {
            job.machine().setState(Machine.State.CHANGING);
            events.add(now + scenario.workload().changeoverBaseTime(), Type.ChangeoverDone, job.machine().id(),
                    () -> job.machine().setState(Machine.State.RUNNING));
        }
    }

    private void release(ChangeoverJob job, Material material) {
        for (Transport t : job.transports(material)) {
            if (!t.predecessors().stream().allMatch(Transport::isDelivered)) {
                throw new IllegalStateException(t.id() + " 的前序搬运还没送达");
            }
            t.setRelease(now);
            enqueue(t);
        }
    }

    private void agvLoaded(Agv agv, Transport t) {
        Location from = t.segment().from();
        if (from.kind() != Location.Kind.WORKSTATION
                && !buffers.take(world.bufferAt(from), t.carrier(), now)) {
            throw new IllegalStateException(t.id() + " 不在 " + world.bufferAt(from).id());
        }
        agv.setLoad(t.carrier());
    }

    private void agvUnloaded(Agv agv, Transport t) {
        agv.setLoad(null);
        agv.setMission(null);
        Location to = t.segment().to();
        if (to.kind() == Location.Kind.WORKSTATION) {
            arrived(t);
        } else if (!buffers.tryPut(world.bufferAt(to), t.carrier(), (b, c, at) -> { }, now)) {
            throw new IllegalStateException("已预留的格子放不进：" + t.id());
        }
    }

    /** 当前段走完：送达，或排到下一段的设备队列。 */
    private void arrived(Transport t) {
        changed = true;
        if (!t.isLastSegment()) {
            t.advance();
            enqueue(t);
            return;
        }
        t.setDelivered(now);
        transports.remove(t.id());
        if (t.job() != null) {
            advanceJob(t.job());
        }
    }

    private void enqueue(Transport t) {
        Location from = t.segment().from();
        switch (t.segment().type()) {
            case FLOOR -> waitingForAgv.get(from.mapId()).add(t);
            case LIFT -> waitingForLift.get(from.workshop()).add(t);
            case RAIL -> waitingForRail.add(t);
        }
    }

    private int ticks(double speed) {
        return (int) Math.ceil(scenario.floors().loadUnload().sampleDuration(agvRandom) * speed - 1e-9);
    }

    private void moveAgvs() {
        for (SimWorld.Floor f : world.floors().values()) {
            agvMotion.step(f.agvs(), now);
            Map<String, Integer> cells = new HashMap<>();
            f.agvs().forEach(a -> cells.put(a.id(), a.cell()));
            validator.checkStep(now, cells, lastCells.getOrDefault(f.map().id(), Map.of()));
            validator.checkPassages(now, f.map(), cells);
            lastCells.put(f.map().id(), cells);
        }
    }
}
