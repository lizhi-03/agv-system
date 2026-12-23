package com.lizhi.sim.engine;

import com.lizhi.sim.config.Scenario;
import com.lizhi.sim.model.Agv;
import com.lizhi.sim.model.ChangeoverJob;
import com.lizhi.sim.model.FloorMap;
import com.lizhi.sim.model.HandoverBuffer;
import com.lizhi.sim.model.Lift;
import com.lizhi.sim.model.Location;
import com.lizhi.sim.model.LoopTrack;
import com.lizhi.sim.model.Machine;
import com.lizhi.sim.model.Material;
import com.lizhi.sim.model.RailCar;
import com.lizhi.sim.model.RailStation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 全部领域对象，由场景和地图建成。Map 都按固定顺序遍历。 */
public class SimWorld {

    /** 一层楼：地图和该层的 AGV。 */
    public record Floor(FloorMap map, List<Agv> agvs) {
    }

    private final Map<String, Floor> floors = new LinkedHashMap<>();
    private final Map<String, FloorMap> maps;
    private final Map<String, HandoverBuffer> buffers = new LinkedHashMap<>();
    private final Map<String, Lift> lifts = new LinkedHashMap<>();
    private final Map<String, Machine> machines = new LinkedHashMap<>();
    private final Map<Material, Location> depots = new LinkedHashMap<>();
    private final LoopTrack track;
    private final List<RailCar> railCars = new ArrayList<>();
    private final List<ChangeoverJob> jobs = new ArrayList<>();

    public SimWorld(Scenario sc, Map<String, FloorMap> maps) {
        this.maps = maps;
        for (FloorMap m : maps.values()) {
            if (m.parkingCells().size() < sc.floors().agvPerFloor()) {
                throw new IllegalArgumentException(m.id() + " 只标了 " + m.parkingCells().size() + " 个停靠位，放不下 "
                        + sc.floors().agvPerFloor() + " 台 AGV");
            }
            List<Agv> agvs = new ArrayList<>();
            for (int i = 0; i < sc.floors().agvPerFloor(); i++) {
                agvs.add(new Agv(m.id() + "-A" + (i + 1), m.parkingCells().get(i)));
            }
            floors.put(m.id(), new Floor(m, agvs));
            m.workstations().forEach((ws, cell) -> {
                String id = m.id() + String.format("-M%02d", Integer.parseInt(ws.substring(1)));
                machines.put(id, new Machine(id,
                        new Location(m.workshop(), m.floor(), Location.Kind.WORKSTATION, cell)));
            });
            m.depots().forEach((material, cell) -> depots.put(material,
                    new Location(m.workshop(), m.floor(), Location.Kind.WORKSTATION, cell)));
        }
        List<RailStation> stations = new ArrayList<>();
        for (Scenario.Station st : sc.rail().stations()) {
            String w = st.workshop();
            int cap = sc.buffers().capacity();
            addBuffer(new HandoverBuffer("B-" + w + "-1F-L", w, 1, HandoverBuffer.Kind.LIFT_DOOR, cap));
            addBuffer(new HandoverBuffer("B-" + w + "-2F-L", w, 2, HandoverBuffer.Kind.LIFT_DOOR, cap));
            HandoverBuffer h = new HandoverBuffer("B-" + w + "-2F-H", w, 2, HandoverBuffer.Kind.RAIL_HANDOVER, cap);
            addBuffer(h);
            lifts.put(w, new Lift("L-" + w, w, sc.lifts().transferTime(), sc.lifts().capacity()));
            stations.add(new RailStation(st.id(), w, st.s(), h, sc.rail().dwell(), sc.rail().dwell()));
        }
        track = new LoopTrack(sc.rail().length(), sc.rail().speed(), sc.rail().followDist(), List.copyOf(stations));
        for (int i = 0; i < sc.rail().cars(); i++) {
            railCars.add(new RailCar("R" + (i + 1), track.length() * i / sc.rail().cars()));
        }
    }

    private void addBuffer(HandoverBuffer b) {
        buffers.put(b.id(), b);
    }

    public Map<String, FloorMap> maps() { return maps; }

    public Map<String, Floor> floors() { return floors; }

    public Map<String, HandoverBuffer> buffers() { return buffers; }

    /** 升降机口或接驳点对应的缓冲。 */
    public HandoverBuffer bufferAt(Location loc) {
        return switch (loc.kind()) {
            case LIFT_DOOR -> buffers.get("B-" + loc.mapId() + "-L");
            case RAIL_HANDOVER -> buffers.get("B-" + loc.mapId() + "-H");
            case WORKSTATION -> throw new IllegalArgumentException("工位没有接驳缓冲");
        };
    }

    /** 车间 → 升降机。 */
    public Map<String, Lift> lifts() { return lifts; }

    public Map<String, Machine> machines() { return machines; }

    /** 一楼取送点。 */
    public Location depot(Material material) {
        Location loc = depots.get(material);
        if (loc == null) {
            throw new IllegalStateException("地图上没有 " + material + " 的取送点");
        }
        return loc;
    }

    public LoopTrack track() { return track; }

    public List<RailCar> railCars() { return railCars; }

    public List<ChangeoverJob> jobs() { return jobs; }
}
