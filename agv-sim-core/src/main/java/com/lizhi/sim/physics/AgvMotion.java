package com.lizhi.sim.physics;

import com.lizhi.sim.model.Agv;

/** AGV 严格按 TimedPath 移动；没有计划的 AGV 不动。 */
public class AgvMotion {

    private final double secondsPerCell;

    public AgvMotion(double cellsPerSecond) {
        this.secondsPerCell = 1 / cellsPerSecond;
    }

    /** 把各 AGV 放到 t 时刻的格子。 */
    public void step(Iterable<Agv> agvs, double t) {
        int tick = (int) Math.floor(t / secondsPerCell + 1e-9);
        for (Agv agv : agvs) {
            if (agv.path() != null) {
                agv.setCell(agv.path().cellAt(tick));
            }
        }
    }
}
