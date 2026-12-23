package com.lizhi.sim.engine;

import com.lizhi.sim.alg.Dispatcher;
import com.lizhi.sim.alg.PrioritizedPlanner;
import com.lizhi.sim.config.Scenario;
import com.lizhi.sim.engine.EventQueue.Event;
import com.lizhi.sim.engine.EventQueue.Type;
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
            ChangeoverPlan p = plans.get(i);
            String jobId = "J" + (i + 1);
            events.add(p.announceTime(), Type.JobAnnounced, jobId, () -> announce(jobId, p));
        }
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
        events.add(plan.loaded() / speed, Type.DwellDone, agv.id(), () -> agvLoaded(agv, t));
        events.add(plan.unloaded() / speed, Type.DwellDone, agv.id(), () -> agvUnloaded(agv, t));
        return true;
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

    // ---- 结果 ----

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
        events.add(now + scenario.workload().unloadTime(), Type.UnloadDone, job.id() + "-tube", () -> {
            job.markUnloaded();
            release(job, Material.KONG_GUAN);
            checkReady(job);
        });
        startDoffing(job);
    }

    private void startDoffing(ChangeoverJob job) {
        if (job.tryStartDoffing()) {
            events.add(now + scenario.workload().doffTime(), Type.UnloadDone, job.id() + "-doff", () -> {
                job.markDoffed();
                release(job, Material.BAOFU_SHA);
                checkReady(job);
            });
        }
    }

    private void checkReady(ChangeoverJob job) {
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
            startDoffing(t.job());
            checkReady(t.job());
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
