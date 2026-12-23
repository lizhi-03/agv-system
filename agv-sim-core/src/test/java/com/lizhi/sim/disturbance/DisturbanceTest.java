package com.lizhi.sim.disturbance;

import static org.junit.jupiter.api.Assertions.*;

import com.lizhi.sim.TestData;
import com.lizhi.sim.alg.FcfsDispatcher;
import com.lizhi.sim.config.Scenario;
import com.lizhi.sim.engine.Simulator;
import com.lizhi.sim.metrics.RunResult;
import com.lizhi.sim.model.Agv;
import com.lizhi.sim.model.ChangeoverJob;
import com.lizhi.sim.model.Lift;
import com.lizhi.sim.model.RailCar;
import com.lizhi.sim.model.Transport;
import com.lizhi.sim.workload.ChangeoverPlan;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

class DisturbanceTest {

    private static Simulator empty() throws IOException {
        return simulator(TestData.with(TestData.base(), 28800, 0, null));
    }

    private static Simulator simulator(Scenario s) throws IOException {
        return new Simulator(s, TestData.maps(), new FcfsDispatcher(), Path.of("."));
    }

    @Test
    @DisplayName("天轨小车故障：停在原地，后车排队，修好后继续")
    void railCarBreakdown() throws IOException {
        Simulator sim = empty();
        RailCar r1 = sim.world().railCars().get(0), r6 = sim.world().railCars().get(5);
        sim.injectBreakdown("R1", 100, 200);
        sim.runUntil(299);
        assertEquals(100, r1.s(), 1e-9);
        assertEquals(RailCar.State.BLOCKED, r6.state());
        assertEquals(97, r6.s(), 1e-6);
        sim.runUntil(310);
        assertEquals(110, r1.s(), 1e-6);
        assertEquals(1, sim.result().breakdowns());
    }

    /** 每隔 1 s 走一步，找到条件第一次成立的时刻。 */
    private static double firstTime(Simulator sim, java.util.function.BooleanSupplier condition) {
        while (!condition.getAsBoolean()) {
            assertTrue(sim.now() < 28800, "条件一直没有成立");
            sim.runUntil(sim.now() + 1);
        }
        return sim.now();
    }

    private static Simulator oneJob() throws IOException {
        Simulator sim = empty();
        sim.injectJob("J1", new ChangeoverPlan("HZ3-1F-M05", 0, 7200, 7200));
        return sim;
    }

    @Test
    @DisplayName("升降机故障：转运中途暂停，剩余时间在修好后做完")
    void liftBreakdown() throws IOException {
        Simulator a = oneJob(), b = oneJob();
        Lift la = a.world().lifts().get("HZ2"), lb = b.world().lifts().get("HZ2");
        double start = firstTime(a, () -> !la.inTransit().isEmpty());
        double due = la.doneAt();
        b.injectBreakdown("L-HZ2", start + 5, 500);
        b.runUntil(due + 400);
        assertFalse(lb.inTransit().isEmpty());
        b.runUntil(start + 506);
        assertEquals(due + 500, lb.doneAt(), 1e-9);
        b.runUntil(due + 501);
        assertNotEquals(due + 500, lb.doneAt());
        b.run();
        assertTrue(b.world().jobs().get(0).transports().stream().allMatch(Transport::isDelivered));
    }

    @Test
    @DisplayName("天轨小车停靠中故障：停靠剩余时间顺延")
    void breakdownWhileDwelling() throws IOException {
        Simulator a = oneJob(), b = oneJob();
        RailCar[] car = new RailCar[1];
        double start = firstTime(a, () -> {
            car[0] = a.world().railCars().stream().filter(c -> c.state() == RailCar.State.DWELLING).findFirst()
                    .orElse(null);
            return car[0] != null;
        });
        double due = car[0].doneAt();
        b.injectBreakdown(car[0].id(), start + 1, 300);
        RailCar same = b.world().railCars().stream().filter(c -> c.id().equals(car[0].id())).findFirst().orElseThrow();
        b.runUntil(due + 299);
        assertEquals(RailCar.State.DWELLING, same.state());
        assertNull(same.load());
        b.runUntil(due + 301);
        assertNotNull(same.load());
    }

    @Test
    @DisplayName("AGV 故障：整层停到修好，装卸和路径整体顺延，无碰撞")
    void agvBreakdown() throws IOException {
        Simulator a = oneJob(), b = oneJob();
        List<Agv> fa = a.world().floors().get("HZ2-1F").agvs(), fb = b.world().floors().get("HZ2-1F").agvs();
        a.runUntil(20);
        b.injectBreakdown("HZ2-1F-A2", 20, 100);
        b.injectBreakdown("HZ2-1F-A3", 60, 100);
        b.runUntil(159);
        for (int i = 0; i < 3; i++) {
            assertEquals(fa.get(i).cell(), fb.get(i).cell());
        }
        // 两次故障重叠，合计停 140 s：之后与没有故障的运行相差 140 s
        a.runUntil(35);
        b.runUntil(175);
        for (int i = 0; i < 3; i++) {
            assertEquals(fa.get(i).cell(), fb.get(i).cell());
        }
        b.run();
        assertTrue(b.world().jobs().get(0).transports().stream().allMatch(Transport::isDelivered));
        assertEquals(0, b.result().collisions());
    }

    @Test
    @DisplayName("预测更新只改预计停机，不改实际停机；停机后不再改")
    void predictionUpdate() throws IOException {
        Simulator sim = oneJob();
        sim.injectPredictionUpdate("J1", 100, 6900);
        sim.injectPredictionUpdate("J1", 8000, 1);
        sim.runUntil(101);
        ChangeoverJob job = sim.world().jobs().get(0);
        assertEquals(6900, job.predictedStop());
        sim.runUntil(9000);
        assertEquals(6900, job.predictedStop());
        assertEquals(7200, job.actualStop());
    }

    @Test
    @DisplayName("四类扰动同时开：可复现，无碰撞，最后全部送完；基础作业与不开扰动时相同")
    void everythingOn() throws IOException {
        Scenario base = TestData.with(TestData.base(), 28800, 2, null);
        Scenario s = TestData.disturbed(base,
                new Scenario.Disturbance(7200, 300, 7200, 300, 7200, 300, 0.5, 900, 300));
        Simulator a = simulator(s), b = simulator(s), calm = simulator(base);
        RunResult ra = a.run();
        assertEquals(ra, b.run());
        assertEquals(a.eventLog(), b.eventLog());
        calm.run();
        assertTrue(ra.breakdowns() > 50, "故障次数 " + ra.breakdowns());
        assertEquals(calm.world().jobs().stream().map(j -> j.id() + j.machine().id() + j.actualStop()).toList(),
                a.world().jobs().stream().filter(j -> j.id().startsWith("J"))
                        .map(j -> j.id() + j.machine().id() + j.actualStop()).toList());
        assertTrue(a.world().jobs().stream().anyMatch(j -> j.id().startsWith("I")));
        a.runUntil(28800 * 3);
        assertEquals(a.world().jobs().size() * 14, a.result().transportsDelivered());
        assertEquals(0, a.result().collisions());
    }

    @Test
    @DisplayName("开了故障却没给维修时长，直接报错")
    void missingRepairTime() {
        assertThrows(IllegalArgumentException.class, () -> new Scenario.Disturbance(7200, 0, 0, 0, 0, 0, 0, 0, 0));
    }
}
