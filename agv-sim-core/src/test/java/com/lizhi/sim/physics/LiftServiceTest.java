package com.lizhi.sim.physics;

import static com.lizhi.sim.physics.Fixture.*;
import static org.junit.jupiter.api.Assertions.*;

import com.lizhi.sim.model.Carrier;
import com.lizhi.sim.model.HandoverBuffer;
import com.lizhi.sim.model.Lift;
import com.lizhi.sim.model.LiftRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class LiftServiceTest {
    private final Fixture f = new Fixture();
    private final Lift lift = lift("L-HZ2", 1, 60);
    private final HandoverBuffer b1 = buffer("B-HZ2-1F-L", 2);
    private final HandoverBuffer b2 = buffer("B-HZ2-2F-L", 2);

    private void put(HandoverBuffer b, Carrier c) {
        assertTrue(f.buffers.tryPut(b, c, (x, y, t) -> fail("不应等待"), f.now));
    }

    private void request(Carrier c, HandoverBuffer from, HandoverBuffer to) {
        put(from, c);
        f.lifts.request(lift, new LiftRequest(c, from, to), f.now);
    }

    @Test
    @DisplayName("2a 先到先得，单次 τ")
    void fifo() {
        Carrier r1 = box("r1"), r2 = box("r2"), r3 = box("r3");
        f.at(0, () -> request(r1, b1, b2));
        f.at(10, () -> request(r2, b2, b1));
        f.at(20, () -> request(r3, b1, b2));
        f.runUntil(200);
        assertEquals(List.of(60.0, 120.0, 180.0), f.liftDoneAt);
        assertEquals(List.of(r1, r3), new ArrayList<>(b2.slots()));
        assertEquals(List.of(r2), new ArrayList<>(b1.slots()));
    }

    @Test
    @DisplayName("2b 同一时刻按进队先后")
    void sameTime() {
        Carrier r4 = box("r4"), r5 = box("r5");
        f.at(5, () -> request(r4, b1, b2));
        f.at(5, () -> request(r5, b1, b2));
        f.runUntil(65);
        assertEquals(List.of(r4), new ArrayList<>(b2.slots()));
        f.runUntil(125);
        assertEquals(List.of(r4, r5), new ArrayList<>(b2.slots()));
    }

    @Test
    @DisplayName("2c 目标层满了升降机原地等，不接下一个请求")
    void destinationFull() {
        Carrier x1 = box("x1"), x2 = box("x2"), r1 = box("r1"), r2 = box("r2");
        put(b2, x1);
        put(b2, x2);
        f.at(0, () -> request(r1, b1, b2));
        f.at(0, () -> request(r2, b1, b2));
        f.at(100, () -> assertEquals(x1, f.buffers.take(b2, f.now).orElseThrow()));
        f.runUntil(99.5);
        assertEquals(List.of(60.0), f.liftDoneAt);
        assertEquals(r1, lift.inTransit().get(0).carrier());
        assertEquals(1, lift.queue().size());
        f.runUntil(100);
        assertEquals(List.of(x2, r1), new ArrayList<>(b2.slots()));
        assertEquals(r2, lift.inTransit().get(0).carrier());
        f.runUntil(200);
        assertEquals(List.of(60.0, 160.0), f.liftDoneAt);
        assertEquals(r2, lift.inTransit().get(0).carrier());
        assertEquals(1, f.buffers.waitingCount(b2));
    }

    @Test
    @DisplayName("2d 升降机取货腾格，等待的 AGV 立刻放进")
    void sourceSlotFreed() {
        Carrier r1 = box("r1"), r2 = box("r2"), r3 = box("r3");
        put(b1, r1);
        put(b1, r2);
        List<Double> placedAt = new ArrayList<>();
        assertFalse(f.buffers.tryPut(b1, r3, (b, c, t) -> placedAt.add(t), 0));
        f.lifts.request(lift, new LiftRequest(r1, b1, b2), 0);
        f.lifts.request(lift, new LiftRequest(r2, b1, b2), 0);
        assertEquals(List.of(0.0), placedAt);
        assertEquals(List.of(r2, r3), new ArrayList<>(b1.slots()));
    }

    @Test
    @DisplayName("补充：capacity 为 2 时只连续带同向请求，不跳过队里反向的")
    void batchSameDirectionOnly() {
        Lift big = lift("L", 2, 60);
        HandoverBuffer up = buffer("up", 9), down = buffer("down", 9);
        String[] ids = {"a", "b", "c", "d", "e"};
        boolean[] goesUp = {true, true, true, false, true};
        for (int i = 0; i < ids.length; i++) {
            Carrier c = box(ids[i]);
            HandoverBuffer from = goesUp[i] ? down : up;
            put(from, c);
            f.lifts.request(big, new LiftRequest(c, from, goesUp[i] ? up : down), 0);
        }
        f.runUntil(300);
        // a 到时升降机空闲，立刻单独出发；之后 b、c 一趟，d 一趟，e 一趟
        assertEquals(List.of(60.0, 120.0, 180.0, 240.0), f.liftDoneAt);
    }
}
