package com.lizhi.sim.model;

import static com.lizhi.sim.model.Segment.Type.FLOOR;
import static com.lizhi.sim.model.Segment.Type.LIFT;
import static com.lizhi.sim.model.Segment.Type.RAIL;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.lizhi.sim.TestData;
import com.lizhi.sim.model.Location.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

class TransportSplitterTest {
    private Map<String, FloorMap> maps;

    @BeforeEach
    void load() throws IOException {
        maps = TestData.maps();
    }

    private Location at(String mapId, String ws) {
        FloorMap m = maps.get(mapId);
        return new Location(m.workshop(), m.floor(), Kind.WORKSTATION, m.workstations().get(ws));
    }

    private Location depot(String mapId, Material material) {
        FloorMap m = maps.get(mapId);
        return new Location(m.workshop(), m.floor(), Kind.WORKSTATION, m.depots().get(material));
    }

    private List<Segment> check(Location from, Location to, Segment.Type... types) {
        List<Segment> segs = new TransportSplitter(maps).split(from, to);
        assertEquals(List.of(types), segs.stream().map(Segment::type).toList());
        assertEquals(from, segs.get(0).from());
        assertEquals(to, segs.get(segs.size() - 1).to());
        for (int i = 1; i < segs.size(); i++) {
            assertEquals(segs.get(i - 1).to(), segs.get(i).from(), "第 " + i + " 段首尾不相接");
        }
        return segs;
    }

    @Test
    @DisplayName("同车间跨层 3 段")
    void sameWorkshop() {
        check(depot("HZ2-1F", Material.BAOFU_LIAO), at("HZ2-2F", "W10"), FLOOR, LIFT, FLOOR);
    }

    @Test
    @DisplayName("跨车间 1F→1F 为 7 段，二楼两段在 U 和 H 之间")
    void groundToGround() {
        List<Segment> s = check(depot("HZ2-1F", Material.BAOFU_LIAO), at("HZ3-1F", "W10"),
                FLOOR, LIFT, FLOOR, RAIL, FLOOR, LIFT, FLOOR);
        assertEquals(List.of(Kind.LIFT_DOOR, Kind.RAIL_HANDOVER), List.of(s.get(2).from().kind(), s.get(2).to().kind()));
        assertEquals(List.of(Kind.RAIL_HANDOVER, Kind.LIFT_DOOR), List.of(s.get(4).from().kind(), s.get(4).to().kind()));
        assertEquals("HZ2", s.get(3).from().workshop());
        assertEquals("HZ3", s.get(3).to().workshop());
    }

    @Test
    @DisplayName("跨车间 1F→2F、2F→1F 各 5 段")
    void fiveSegments() {
        check(depot("HZ2-1F", Material.BAOFU_LIAO), at("HZ5-2F", "W10"), FLOOR, LIFT, FLOOR, RAIL, FLOOR);
        check(at("HZ4-2F", "W10"), depot("HZ1-1F", Material.BAOFU_SHA), FLOOR, RAIL, FLOOR, LIFT, FLOOR);
    }

    @Test
    @DisplayName("跨车间 2F→2F 为 3 段，同层 1 段")
    void upperFloorAndSameFloor() {
        check(at("HZ3-2F", "W10"), at("HZ4-2F", "W10"), FLOOR, RAIL, FLOOR);
        check(at("HZ3-1F", "W10"), at("HZ3-1F", "W11"), FLOOR);
    }

    @Test
    @DisplayName("车间 1 二楼 U = (13, 26)，H = (24, 17)")
    void marksFromMap() {
        FloorMap m = maps.get("HZ1-2F");
        assertEquals(m.cell(13, 26), m.liftDoor());
        assertEquals(m.cell(24, 17), m.handover());
    }
}
