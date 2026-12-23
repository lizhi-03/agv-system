package com.lizhi.sim.alg;

import com.lizhi.sim.engine.SimWorld;
import com.lizhi.sim.engine.Simulator;
import com.lizhi.sim.model.Agv;
import com.lizhi.sim.model.Location;
import com.lizhi.sim.model.RailCar;
import com.lizhi.sim.model.Transport;

import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/**
 * 先到先服务：各设备按段到达的先后派工，同一段选最近的空闲设备。
 * 下一站缓冲没有空格的段先跳过，等腾格后再派。
 */
public class FcfsDispatcher implements Dispatcher {

    @Override
    public void dispatch(Simulator sim) {
        SimWorld world = sim.world();
        for (String mapId : world.floors().keySet()) {
            dispatchFloor(sim, mapId);
        }
        for (String workshop : world.lifts().keySet()) {
            sim.waitingForLift(workshop).removeIf(sim::startLift);
        }
        dispatchRail(sim);
    }

    private void dispatchFloor(Simulator sim, String mapId) {
        List<Agv> agvs = sim.world().floors().get(mapId).agvs();
        for (Iterator<Transport> it = sim.waitingForAgv(mapId).iterator(); it.hasNext(); ) {
            List<Agv> idle = agvs.stream().filter(a -> a.mission() == null).toList();
            if (idle.isEmpty()) {
                return;
            }
            Transport t = it.next();
            if (!sim.canEnterNext(t)) {
                continue;
            }
            int pickup = t.segment().from().cell();
            boolean started = idle.stream()
                    .sorted(Comparator.<Agv>comparingInt(a -> sim.planner(mapId).distance(a.cell(), pickup))
                            .thenComparing(Agv::id))
                    .anyMatch(a -> sim.startAgv(a, t));
            if (started) {
                it.remove();
            }
        }
    }

    private void dispatchRail(Simulator sim) {
        for (Iterator<Transport> it = sim.waitingForRail().iterator(); it.hasNext(); ) {
            Transport t = it.next();
            Location from = t.segment().from();
            double s = sim.world().track().stationOf(from.workshop()).s();
            RailCar car = sim.world().railCars().stream().filter(c -> c.chain().isEmpty() && !c.broken())
                    .min(Comparator.<RailCar>comparingDouble(c -> sim.world().track().distance(c.s(), s))
                            .thenComparing(RailCar::id))
                    .orElse(null);
            if (car == null) {
                return;
            }
            sim.startRail(car, t);
            it.remove();
        }
    }
}
