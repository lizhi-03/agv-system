package com.lizhi.sim.alg;

import static org.junit.jupiter.api.Assertions.*;

import com.lizhi.sim.TestData;
import com.lizhi.sim.model.Agv;
import com.lizhi.sim.model.FloorMap;
import com.lizhi.sim.physics.CollisionValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class PrioritizedPlannerTest {

    @Test
    @DisplayName("路径长度等于最短路，按时装卸，最后回停靠位")
    void singleAgvShortest() throws IOException {
        FloorMap m = TestData.maps().get("HZ1-2F");
        Agv a = new Agv("A1", m.parkingCells().get(0));
        PrioritizedPlanner p = new PrioritizedPlanner(m, List.of(a));
        PrioritizedPlanner.Plan plan = p.plan(a, 10.3, m.liftDoor(), 20, m.handover(), 15);
        int toLift = p.distance(a.parkingCell(), m.liftDoor());
        int toHandover = p.distance(m.liftDoor(), m.handover());
        assertEquals(11 + toLift + 20, plan.loaded());
        assertEquals(plan.loaded() + toHandover + 15, plan.unloaded());
        assertEquals(m.liftDoor(), plan.path().cellAt(plan.loaded()));
        assertEquals(m.handover(), plan.path().cellAt(plan.unloaded()));
        assertEquals(a.parkingCell(), plan.path().cellAt(plan.path().end()));
        assertEquals(10, plan.path().start());
    }

    /** 10 层都试：3 台车同时去同一个升降机口，再分别去不同地方。 */
    @Test
    @DisplayName("3 台车抢同一个升降机口，规划结果无冲突，也不同时进互斥窄通道")
    void contention() throws IOException {
        for (FloorMap m : TestData.maps().values()) {
            List<Agv> agvs = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                agvs.add(new Agv(m.id() + "-A" + (i + 1), m.parkingCells().get(i)));
            }
            List<Integer> goals = new ArrayList<>(m.workstations().values());
            goals.addAll(m.depots().values());
            PrioritizedPlanner planner = new PrioritizedPlanner(m, agvs);
            for (int i = 0; i < 3; i++) {
                int goal = goals.get((goals.size() - 1) * i / 2);
                PrioritizedPlanner.Plan plan = planner.plan(agvs.get(i), 0, m.liftDoor(), 20, goal, 20);
                assertNotNull(plan, m.id());
                agvs.get(i).setPath(plan.path());
            }
            CollisionValidator v = new CollisionValidator(() -> { });
            v.validate(agvs.stream().map(Agv::path).toList());
            int end = agvs.stream().mapToInt(a -> a.path().end()).max().orElseThrow();
            for (int t = 0; t <= end; t++) {
                v.checkPassages(t, m, Map.of("A1", agvs.get(0).path().cellAt(t), "A2", agvs.get(1).path().cellAt(t),
                        "A3", agvs.get(2).path().cellAt(t)));
            }
        }
    }

    @Test
    @DisplayName("每层的每个工位都能从停靠位走到，不穿过别人的停靠位")
    void everyWorkstationReachable() throws IOException {
        for (FloorMap m : TestData.maps().values()) {
            List<Agv> agvs = m.parkingCells().stream().map(c -> new Agv("P" + c, c)).toList();
            PrioritizedPlanner p = new PrioritizedPlanner(m, agvs);
            m.workstations().forEach((id, cell) -> {
                for (Agv a : agvs) {
                    assertNotEquals(Integer.MAX_VALUE, p.distance(cell, a.parkingCell()), m.id() + " " + id);
                }
            });
        }
    }
}
