package com.lizhi.sim.physics;

import static com.lizhi.sim.physics.Fixture.*;
import static org.junit.jupiter.api.Assertions.*;

import com.lizhi.sim.model.Carrier;
import com.lizhi.sim.model.HandoverBuffer;
import com.lizhi.sim.model.RailCar;
import com.lizhi.sim.model.RailStation;
import com.lizhi.sim.model.RailStop;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class BufferRulesTest {
    private static final double S_HZ2 = 321.038;
    private static final double EPS = 1e-6;

    @Test
    @DisplayName("3a、3b、3d、3e 满了小车停站等，腾空后继续，后车排队")
    void railUnloadBlocked() {
        Fixture f = new Fixture();
        f.now = -5; // 停靠 5 s，使三次卸货的 DwellDone 落在 t = 0、10、20
        HandoverBuffer b = buffer("B-HZ2-2F-H", 2);
        RailStation st = station("S-HZ2", S_HZ2, b, 5);
        RailCar[] cars = new RailCar[4];
        Carrier[] boxes = new Carrier[3];
        for (int i = 0; i < 4; i++) {
            cars[i] = new RailCar("K" + (i + 1), S_HZ2 - 10 * i);
            if (i < 3) {
                boxes[i] = box("c" + (i + 1));
                cars[i].setLoad(boxes[i]);
                cars[i].chain().add(new RailStop(st, RailStop.Action.UNLOAD, null));
            }
        }
        f.rail(cars);
        f.afterStep.add(() -> f.buffers.checkInvariant(b));
        List<Object> taken = new ArrayList<>();
        f.at(50, () -> taken.add(f.buffers.take(b, f.now).orElseThrow()));

        f.runUntil(49.5);
        assertEquals(3, f.dwellDoneAt.size());
        for (int i = 0; i < 3; i++) {
            assertEquals(10.0 * i, f.dwellDoneAt.get(i), EPS);
        }
        assertEquals(List.of(boxes[0], boxes[1]), new ArrayList<>(b.slots()));
        assertEquals(RailCar.State.DWELLING, cars[2].state());
        assertSame(boxes[2], cars[2].load());
        assertEquals(1, f.buffers.waitingCount(b));
        assertEquals(S_HZ2 - 3, cars[3].s(), EPS);
        assertEquals(RailCar.State.BLOCKED, cars[3].state());

        f.runUntil(50);
        assertEquals(List.of(boxes[0]), taken);
        assertEquals(List.of(boxes[1], boxes[2]), new ArrayList<>(b.slots()));
        assertNull(cars[2].load());
        assertEquals(S_HZ2, cars[2].s(), EPS);
        f.runUntil(50.5);
        assertEquals(S_HZ2 + 0.5, cars[2].s(), EPS);
        f.runUntil(51);
        assertEquals(S_HZ2 - 2.5, cars[3].s(), EPS);
        f.buffers.checkInvariant(b);
    }

    @Test
    @DisplayName("3c 先等先放")
    void waitersFifo() {
        BufferRules rules = new BufferRules();
        HandoverBuffer b = buffer("B", 1);
        List<String> placed = new ArrayList<>();
        BufferRules.Upstream up = (x, c, t) -> placed.add(c.id() + "@" + t);
        assertTrue(rules.tryPut(b, box("c0"), up, 0));
        assertFalse(rules.tryPut(b, box("c1"), up, 1));
        assertFalse(rules.tryPut(b, box("c2"), up, 2));
        assertEquals("c0", rules.take(b, 10).orElseThrow().id());
        assertEquals(List.of("c1@10.0"), placed);
        assertEquals(1, rules.waitingCount(b));
        rules.checkInvariant(b);
    }

    @Test
    @DisplayName("补充：小车先到、货后到时，停站等到货再走")
    void railLoadWaitsForCarrier() {
        Fixture f = new Fixture();
        HandoverBuffer b = buffer("B", 2);
        Carrier c = box("c");
        RailCar k = new RailCar("K", 0);
        k.chain().add(new RailStop(station("S", 10, b, 5), RailStop.Action.LOAD, c));
        f.rail(k);
        f.at(30, () -> assertTrue(f.buffers.tryPut(b, c, null, f.now)));
        f.runUntil(29.5);
        assertEquals(RailCar.State.DWELLING, k.state());
        assertNull(k.load());
        f.runUntil(31);
        assertSame(c, k.load());
        assertEquals(11, k.s(), EPS);
        f.buffers.checkInvariant(b);
    }

    /**
     * 不预留时的死锁：接驳点被上行货占满，站上的小车卸不下下行货，来装上行货的空车堵在它后面。
     * 记录现象，作第 4 章准入约束的对照。
     */
    @Test
    @DisplayName("上行货占满接驳点时，天轨与缓冲互等而死锁")
    void deadlockWithoutReservation() {
        Fixture f = new Fixture();
        HandoverBuffer b = buffer("B-HZ2-2F-H", 2);
        RailStation hz2 = station("S-HZ2", 100, b, 5);
        Carrier up1 = box("up1"), up2 = box("up2"), down = box("down");
        assertTrue(f.buffers.tryPut(b, up1, null, 0));
        assertTrue(f.buffers.tryPut(b, up2, null, 0));
        RailCar loaded = new RailCar("K1", 50), empty = new RailCar("K2", 40);
        loaded.setLoad(down);
        loaded.chain().add(new RailStop(hz2, RailStop.Action.UNLOAD, down));
        empty.chain().add(new RailStop(hz2, RailStop.Action.LOAD, up1));
        f.rail(loaded, empty);
        f.runUntil(3600);
        assertEquals(RailCar.State.DWELLING, loaded.state());
        assertSame(down, loaded.load());
        assertEquals(RailCar.State.BLOCKED, empty.state());
        assertEquals(2, b.slots().size());
    }

    @Test
    @DisplayName("预留：上行最多占 容量 − 1 格，预留的格子别人放不进")
    void reservation() {
        BufferRules rules = new BufferRules();
        HandoverBuffer b = buffer("B", 2);
        Carrier up1 = box("up1"), up2 = box("up2"), down1 = box("down1"), down2 = box("down2");
        assertTrue(rules.tryReserve(b, up1, true));
        assertFalse(rules.tryReserve(b, up2, true));
        assertTrue(rules.tryReserve(b, down1, false));
        List<String> placed = new ArrayList<>();
        assertFalse(rules.tryPut(b, down2, (x, c, t) -> placed.add(c.id()), 1));
        assertTrue(rules.tryPut(b, up1, null, 2));
        assertTrue(rules.tryPut(b, down1, null, 3));
        assertTrue(rules.take(b, up1, 4));
        assertEquals(List.of("down2"), placed);
        assertFalse(rules.canReserve(b, true));
        assertTrue(rules.take(b, down1, 5));
        assertTrue(rules.tryReserve(b, up2, true));
        rules.checkInvariant(b);
    }
}
