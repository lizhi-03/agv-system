package com.lizhi.sim.bound;

import static org.junit.jupiter.api.Assertions.*;

import com.lizhi.sim.TestData;
import com.lizhi.sim.alg.FcfsDispatcher;
import com.lizhi.sim.config.Distribution;
import com.lizhi.sim.config.Scenario;
import com.lizhi.sim.engine.SimWorld;
import com.lizhi.sim.engine.Simulator;
import com.lizhi.sim.model.ChangeoverJob;
import com.lizhi.sim.workload.ChangeoverPlan;
import com.lizhi.sim.workload.JobFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;

class QueueingBoundTest {

    /** 所有服务时间取常数：天轨停靠 30 s、升降机 60 s、AGV 装卸 20 s。 */
    private static Scenario constant(double rate) throws IOException {
        Scenario s = TestData.with(TestData.base(), 28800, rate, null);
        Scenario.Rail r = s.rail();
        Scenario.Floors f = s.floors();
        return new Scenario(s.name(), s.seed(), s.horizon(), s.warmup(), s.dt(), s.replanPeriod(),
                new Scenario.Rail(r.length(), r.speed(), r.followDist(), r.cars(), r.stations(),
                        Distribution.constant(30)),
                new Scenario.Lifts(Distribution.constant(60), 1), s.buffers(),
                new Scenario.Floors(f.maps(), f.agvPerFloor(), f.agvSpeedCellsPerSec(), Distribution.constant(20)),
                s.workload(), s.disturbance());
    }

    @Test
    @DisplayName("定理 3.2：升降机和天轨站的能力与手算一致")
    void handComputedRates() throws IOException {
        Scenario s = constant(4);
        SimWorld w = new SimWorld(s, TestData.maps());
        QueueingBound b = new QueueingBound(s, w);
        double all = w.machines().size();
        double hz1 = w.machines().keySet().stream().filter(m -> m.startsWith("HZ1")).count();
        double hz3low = w.machines().keySet().stream().filter(m -> m.startsWith("HZ3-1F")).count();
        // HZ1 升降机：空载具车和包覆纱共 8 车都要过（HZ1 只有二楼有机台）
        assertEquals(3600 / (60 * 8.0), b.resourceRates().get("L-HZ1"), 1e-9);
        // HZ3 升降机：只有 HZ3 一楼的机台用，每次换批 14 趟
        assertEquals(3600 / (60 * 14 * hz3low / all), b.resourceRates().get("L-HZ3"), 1e-9);
        // HZ1 天轨站：别的车间每次换批 8 车；HZ1 自己的机台 6 车（包覆料、空包覆管）
        assertEquals(3600 / (30 * (8 * (all - hz1) + 6 * hz1) / all), b.resourceRates().get("S-HZ1"), 1e-9);
        assertEquals(b.maxRate(), b.resourceRates().get(b.bottleneck()));
    }

    @Test
    @DisplayName("定理 3.2：天轨车队能力 = 车数 / (n · (C / 2v + 装 + 卸))，是当前参数下的瓶颈")
    void railFleetRate() throws IOException {
        Scenario s = constant(4);
        SimWorld w = new SimWorld(s, TestData.maps());
        QueueingBound b = new QueueingBound(s, w);
        double all = w.machines().size();
        double hz1 = w.machines().keySet().stream().filter(m -> m.startsWith("HZ1")).count();
        double hz2 = w.machines().keySet().stream().filter(m -> m.startsWith("HZ2")).count();
        // 天轨段数：HZ1 的机台 6（不含空载具车、包覆纱），HZ2 的机台 8（不含包覆料、空包覆管），其余 14
        double n = (6 * hz1 + 8 * hz2 + 14 * (all - hz1 - hz2)) / all;
        // 来回两段的载货里程正好凑成一圈，所以平均每段半圈，与站位和巡行方向无关
        double service = 448 / 2.0 + 30 + 30;
        assertEquals(3600 * 6 / (n * service), b.resourceRates().get(QueueingBound.RAIL_FLEET), 1e-6);
        assertEquals(QueueingBound.RAIL_FLEET, b.bottleneck());
    }

    @Test
    @DisplayName("单次换批下界：天轨一圈 + 起点站装卸；停机晚时由停机时刻决定")
    void completionBound() throws IOException {
        Scenario s = constant(4);
        SimWorld w = new SimWorld(s, TestData.maps());
        QueueingBound b = new QueueingBound(s, w);
        JobFactory jobs = new JobFactory(w);
        // HZ3 一楼：升降机 14 趟 × 60 = 840，大于一圈 448 + 60 = 508
        ChangeoverJob early = jobs.create("a", new ChangeoverPlan("HZ3-1F-M05", 0, 0, 0));
        assertEquals(840, b.completionLowerBound(early), 1e-9);
        // HZ3 二楼：不用本车间升降机，HZ1 升降机 8 趟 = 480，天轨 508
        // 停机后：300 + (409.238 − 290.266) + 60 + 60 = 538.972
        ChangeoverJob upper = jobs.create("b", new ChangeoverPlan("HZ3-2F-M05", 0, 0, 0));
        assertEquals(538.972, b.completionLowerBound(upper), 1e-6);
        ChangeoverJob late = jobs.create("c", new ChangeoverPlan("HZ3-2F-M05", 0, 5000, 5000));
        assertEquals(5538.972, b.completionLowerBound(late), 1e-6);
    }

    @Test
    @DisplayName("服务时间为常数时，满负荷实测能力和每次换批完成时间都不越界")
    void simulationRespectsBounds() throws IOException {
        for (double rate : new double[]{1, 10}) {
            Scenario s = constant(rate);
            Simulator sim = new Simulator(s, TestData.maps(), new FcfsDispatcher(), Path.of("."));
            sim.run();
            BoundReport r = BoundReport.of(sim);
            assertTrue(r.throughputRatio() > 0 && r.throughputRatio() < 1, r.toString());
            assertTrue(r.agvApproxRatio() < 1, r.toString());
            QueueingBound b = new QueueingBound(s, sim.world());
            int finished = 0;
            for (ChangeoverJob job : sim.world().jobs()) {
                if (job.transports().stream().allMatch(t -> t.isDelivered())) {
                    finished++;
                    assertTrue(BoundReport.completionTime(job) >= b.completionLowerBound(job), job.id());
                }
            }
            assertTrue(rate > 1 || finished > 0);
        }
    }
}
