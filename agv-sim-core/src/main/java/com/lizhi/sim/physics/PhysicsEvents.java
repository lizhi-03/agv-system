package com.lizhi.sim.physics;

import com.lizhi.sim.model.Lift;
import com.lizhi.sim.model.RailCar;

/** physics 要往事件队列里排的事件。 */
public interface PhysicsEvents {
    void dwellDone(double at, RailCar car);

    void liftTransferDone(double at, Lift lift);
}
