package com.lizhi.sim.engine;

import static org.junit.jupiter.api.Assertions.*;

import com.lizhi.sim.TestData;
import com.lizhi.sim.alg.FcfsDispatcher;
import com.lizhi.sim.config.Scenario;
import com.lizhi.sim.metrics.RunResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;

/** 碰撞、窄通道、车距、环序每步都查，违规会直接抛异常。 */
class SimulatorTest {

    private static Simulator simulator(Scenario s) throws IOException {
        return new Simulator(s, TestData.maps(), new FcfsDispatcher(), Path.of("."));
    }

    @Test
    @DisplayName("确定性：同种子两次运行，事件序列和指标完全一致；换种子则不同")
    void deterministic() throws IOException {
        Scenario s = TestData.with(TestData.base(), 14400, 4, null);
        Simulator a = simulator(s), b = simulator(s), c = simulator(s.withSeed(1));
        RunResult ra = a.run();
        assertEquals(ra, b.run());
        assertEquals(a.eventLog(), b.eventLog());
        assertFalse(a.eventLog().isEmpty());
        c.run();
        assertNotEquals(a.eventLog(), c.eventLog());
    }

    @Test
    @DisplayName("基准场景 8 小时：30 s 内跑完，碰撞为 0")
    void fullDay() throws IOException {
        Simulator sim = simulator(TestData.base());
        RunResult r = assertTimeout(Duration.ofSeconds(30), sim::run);
        assertEquals(0, r.collisions());
        assertTrue(r.transportsDelivered() > 100, r.toString());
    }

    @Test
    @DisplayName("高负载下不死锁：8 小时内到的作业最后全部送完")
    void drainsUnderHeavyLoad() throws IOException {
        for (long seed = 1; seed <= 3; seed++) {
            Simulator sim = simulator(TestData.with(TestData.base(), 28800, 10, null).withSeed(seed));
            sim.runUntil(28800);
            int all = sim.world().jobs().size() * 14;
            for (double t = 28800; sim.result().transportsDelivered() < all; t += 3600) {
                int before = sim.result().transportsDelivered();
                sim.runUntil(t + 3600);
                assertTrue(sim.result().transportsDelivered() > before, "种子 " + seed + "，t=" + t + " 起一小时没有送达");
            }
            assertEquals(0, sim.result().collisions());
        }
    }
}
