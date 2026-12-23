package com.lizhi.sim.model;

import com.lizhi.sim.model.Location.Kind;
import com.lizhi.sim.model.Segment.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 分段规则（开发文档 v3 第 1.2 节）。跨车间且起终点都在一楼为 7 段。 */
public class TransportSplitter {

    private final Map<String, FloorMap> maps;

    public TransportSplitter(Map<String, FloorMap> maps) {
        this.maps = maps;
    }

    public List<Segment> split(Location from, Location to) {
        List<Segment> out = new ArrayList<>();
        if (from.workshop().equals(to.workshop())) {
            if (from.floor() == to.floor()) {
                out.add(new Segment(Type.FLOOR, from, to));
            } else {
                Location a = liftDoor(from.workshop(), from.floor());
                Location b = liftDoor(to.workshop(), to.floor());
                out.add(new Segment(Type.FLOOR, from, a));
                out.add(new Segment(Type.LIFT, a, b));
                out.add(new Segment(Type.FLOOR, b, to));
            }
            return out;
        }
        Location h1 = handover(from.workshop());
        Location h2 = handover(to.workshop());
        if (from.floor() == 1) {
            Location u1 = liftDoor(from.workshop(), 1);
            Location u2 = liftDoor(from.workshop(), 2);
            out.add(new Segment(Type.FLOOR, from, u1));
            out.add(new Segment(Type.LIFT, u1, u2));
            out.add(new Segment(Type.FLOOR, u2, h1));
        } else {
            out.add(new Segment(Type.FLOOR, from, h1));
        }
        out.add(new Segment(Type.RAIL, h1, h2));
        if (to.floor() == 1) {
            Location u2 = liftDoor(to.workshop(), 2);
            Location u1 = liftDoor(to.workshop(), 1);
            out.add(new Segment(Type.FLOOR, h2, u2));
            out.add(new Segment(Type.LIFT, u2, u1));
            out.add(new Segment(Type.FLOOR, u1, to));
        } else {
            out.add(new Segment(Type.FLOOR, h2, to));
        }
        return out;
    }

    private Location liftDoor(String workshop, int floor) {
        return new Location(workshop, floor, Kind.LIFT_DOOR, map(workshop, floor).liftDoor());
    }

    private Location handover(String workshop) {
        return new Location(workshop, 2, Kind.RAIL_HANDOVER, map(workshop, 2).handover());
    }

    private FloorMap map(String workshop, int floor) {
        FloorMap m = maps.get(workshop + "-" + floor + "F");
        if (m == null) {
            throw new IllegalArgumentException("没有楼层地图 " + workshop + "-" + floor + "F");
        }
        return m;
    }
}
