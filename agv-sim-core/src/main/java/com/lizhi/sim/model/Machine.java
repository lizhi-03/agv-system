package com.lizhi.sim.model;

/** 包覆机。编号 HZ3-1F-M05 对应地图上的工位 W5。 */
public class Machine {

    public enum State { RUNNING, WAIT_CHANGEOVER, STOPPED, CHANGING }

    private final String id;
    private final Location workstation;
    private State state = State.RUNNING;

    public Machine(String id, Location workstation) {
        this.id = id;
        this.workstation = workstation;
    }

    public String id() { return id; }

    public Location workstation() { return workstation; }

    public State state() { return state; }

    public void setState(State state) { this.state = state; }
}
