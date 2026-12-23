package com.lizhi.sim.physics;

import static com.lizhi.sim.physics.Fixture.*;
import static org.junit.jupiter.api.Assertions.*;

import com.lizhi.sim.model.RailCar;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

class RailMotionTest {
    private static final double EPS = 1e-9;

    @Test
    @DisplayName("1a 单车一圈 = C / v + 停靠时间")
    void singleLap() {
        Fixture f = new Fixture();
        RailCar a = pauseAt(new RailCar("A", 0), 100, 30);
        f.rail(a);
        f.runUntil(99.5);
        assertEquals(RailCar.State.MOVING, a.state());
        f.runUntil(100);
        assertEquals(100, a.s(), EPS);
        assertEquals(RailCar.State.DWELLING, a.state());
        f.runUntil(477.5);
        assertEquals(List.of(130.0), f.dwellDoneAt);
        assertEquals(447.5, a.s(), EPS);
        f.runUntil(478);
        assertEquals(0, a.s(), EPS);
    }

    @Test
    @DisplayName("1a 补充：到站时刻取精确值，不取步末")
    void exactArrival() {
        Fixture f = new Fixture();
        f.rail(pauseAt(new RailCar("A", 0), 100.2, 30));
        f.runUntil(140);
        assertEquals(130.2, f.dwellDoneAt.get(0), EPS);
    }

    @Test
    @DisplayName("1b、1c 前车停靠时后车排队，全程车距不小于 d、环序不变")
    void followAndQueue() {
        Fixture f = new Fixture();
        RailCar a = pauseAt(new RailCar("A", 10), 50, 20);
        RailCar b = new RailCar("B", 0);
        f.rail(b, a);
        f.afterStep.add(() -> assertTrue(a.s() - b.s() >= D - EPS, "t=" + f.now + " 车距 " + (a.s() - b.s())));
        f.runUntil(40);
        assertEquals(RailCar.State.DWELLING, a.state());
        assertEquals(40, b.s(), EPS);
        f.runUntil(47);
        assertEquals(47, b.s(), EPS);
        f.runUntil(50);
        assertEquals(47, b.s(), EPS);
        assertEquals(RailCar.State.BLOCKED, b.state());
        f.runUntil(60);
        assertEquals(List.of(60.0), f.dwellDoneAt);
        f.runUntil(60.5);
        assertEquals(50.5, a.s(), EPS);
        assertEquals(47, b.s(), EPS);
        f.runUntil(61);
        assertEquals(47.5, b.s(), EPS);
        f.runUntil(300);
    }

    @Test
    @DisplayName("1d 前车跨过 0 点不算超车")
    void wrapAround() {
        Fixture f = new Fixture();
        RailCar a = pauseAt(new RailCar("A", 446), 2, 10);
        RailCar b = new RailCar("B", 440);
        f.rail(a, b);
        f.runUntil(4);
        assertEquals(2, a.s(), EPS);
        assertEquals(RailCar.State.DWELLING, a.state());
        f.runUntil(7);
        assertEquals(447, b.s(), EPS);
        f.runUntil(8);
        assertEquals(447, b.s(), EPS);
        assertEquals(RailCar.State.BLOCKED, b.state());
        assertEquals(3, a.s() + C - b.s(), EPS);
    }

    @Test
    @DisplayName("1e 初始车距小于 d 时构造就抛异常")
    void tooCloseAtStart() {
        Fixture f = new Fixture();
        assertThrows(IllegalStateException.class, () -> f.rail(new RailCar("A", 10), new RailCar("B", 8)));
    }
}
