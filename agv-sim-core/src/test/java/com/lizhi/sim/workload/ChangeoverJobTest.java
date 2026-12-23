package com.lizhi.sim.workload;

import static org.junit.jupiter.api.Assertions.*;

import com.lizhi.sim.TestData;
import com.lizhi.sim.alg.FcfsDispatcher;
import com.lizhi.sim.engine.SimWorld;
import com.lizhi.sim.engine.Simulator;
import com.lizhi.sim.model.ChangeoverJob;
import com.lizhi.sim.model.Material;
import com.lizhi.sim.model.Transport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.SplittableRandom;

class ChangeoverJobTest {

    private static ChangeoverJob newJob() throws IOException {
        SimWorld world = new SimWorld(TestData.base(), TestData.maps());
        return new JobFactory(world).create("J1", new ChangeoverPlan("HZ3-1F-M05", 0, 1800, 2000));
    }

    private static void deliver(ChangeoverJob job, Material m, double at) {
        job.transports(m).forEach(t -> t.setDelivered(at));
    }

    @Test
    @DisplayName("一次换批 14 次搬运：3 料、4 空载具车、3 空管、4 纱")
    void fourteenTransports() throws IOException {
        ChangeoverJob job = newJob();
        assertEquals(14, job.transports().size());
        assertEquals(3, job.transports(Material.BAOFU_LIAO).size());
        assertEquals(4, job.transports(Material.KONG_ZAIJU).size());
        assertEquals(3, job.transports(Material.KONG_GUAN).size());
        assertEquals(4, job.transports(Material.BAOFU_SHA).size());
        for (Transport t : job.transports(Material.BAOFU_SHA)) {
            assertEquals(job.transports(Material.KONG_ZAIJU), t.predecessors());
        }
    }

    @Test
    @DisplayName("停机等待 = 开机条件满足时刻 − 实际停机时刻，三个条件缺一不可")
    void downtimeDefinition() throws IOException {
        ChangeoverJob job = newJob();
        deliver(job, Material.KONG_ZAIJU, 1500);
        job.markStopped();
        assertFalse(job.tryReleaseYarn(), "还没落纱完");
        assertFalse(job.tryReady(2100), "还没落纱完");
        job.markDoffed();
        assertTrue(job.tryReleaseYarn());
        assertFalse(job.tryReleaseYarn());
        assertFalse(job.tryReady(2300), "包覆料没到");
        deliver(job, Material.BAOFU_LIAO, 2500);
        assertTrue(job.tryReady(2500));
        assertEquals(500, job.downtime());
    }

    @Test
    @DisplayName("按时到位：7 车都在停机时刻或之前送到，正好在停机时刻也算，回收类和 doffTime 不影响")
    void onTimeBoundary() throws IOException {
        ChangeoverJob job = newJob();
        deliver(job, Material.KONG_ZAIJU, 1500);
        assertFalse(job.deliveredOnTime(), "包覆料没到");
        deliver(job, Material.BAOFU_LIAO, 2000);
        assertTrue(job.deliveredOnTime());
        job.transports(Material.BAOFU_LIAO).get(2).setDelivered(2000.5);
        assertFalse(job.deliveredOnTime());
    }

    @Test
    @DisplayName("在仿真里先后约束生效，回收不影响开机，14 次全部送完")
    void precedenceInSimulation(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("one.csv"), ReplayWorkload.HEADER + "\nHZ3-1F-M05,0,7200,7200\n");
        Simulator sim = new Simulator(TestData.with(TestData.base(), 28800, 0, "one.csv"), TestData.maps(),
                new FcfsDispatcher(), dir);
        sim.run();
        ChangeoverJob job = sim.world().jobs().get(0);
        assertTrue(job.transports().stream().allMatch(Transport::isDelivered));
        assertTrue(job.deliveredOnTime());
        // 物料提前到位时，停机等待只剩落纱 300 s
        assertEquals(300, job.downtime(), 1e-9);
        for (Transport t : job.transports(Material.KONG_GUAN)) {
            assertEquals(7500, t.release(), 1e-9);
        }
        for (Transport t : job.transports(Material.BAOFU_SHA)) {
            assertEquals(7500, t.release(), 1e-9);
            assertTrue(t.predecessors().stream().allMatch(p -> p.delivered() <= t.release()));
            assertTrue(t.delivered() > 7500);
        }
    }

    @Test
    @DisplayName("物料晚到时，落纱仍从停机起算；包覆纱等空载具车到齐才运走")
    void lateDelivery(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("late.csv"), ReplayWorkload.HEADER + "\nHZ3-1F-M05,0,0,0\n");
        Simulator sim = new Simulator(TestData.with(TestData.base(), 28800, 0, "late.csv"), TestData.maps(),
                new FcfsDispatcher(), dir);
        sim.run();
        ChangeoverJob job = sim.world().jobs().get(0);
        double carriers = job.transports(Material.KONG_ZAIJU).stream().mapToDouble(Transport::delivered).max()
                .orElseThrow();
        double materials = job.transports(Material.BAOFU_LIAO).stream().mapToDouble(Transport::delivered).max()
                .orElseThrow();
        assertTrue(carriers > 300 && materials > 300);
        assertEquals(Math.max(carriers, materials), job.downtime(), 1e-9);
        assertEquals(300, job.transports(Material.KONG_GUAN).get(0).release(), 1e-9);
        assertEquals(carriers, job.transports(Material.BAOFU_SHA).get(0).release(), 1e-9);
        assertFalse(job.deliveredOnTime());
    }

    @Test
    @DisplayName("随机换批：同种子相同，机台不重复")
    void randomWorkload() throws IOException {
        SimWorld world = new SimWorld(TestData.base(), TestData.maps());
        var ids = java.util.List.copyOf(world.machines().keySet());
        var w = TestData.base().workload();
        var a = RandomWorkload.generate(w, 28800, ids, new SplittableRandom(7));
        assertEquals(a, RandomWorkload.generate(w, 28800, ids, new SplittableRandom(7)));
        assertNotEquals(a, RandomWorkload.generate(w, 28800, ids, new SplittableRandom(8)));
        assertEquals(a.size(), a.stream().map(ChangeoverPlan::machine).distinct().count());
    }
}
