package com.lizhi.sim.alg;

import com.lizhi.sim.engine.Simulator;

/** 派工：把等待中的段交给空闲设备。有事件发生后、以及每个 replanPeriod 调用一次。 */
public interface Dispatcher {
    void dispatch(Simulator sim);
}
