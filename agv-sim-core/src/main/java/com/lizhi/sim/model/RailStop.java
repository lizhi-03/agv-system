package com.lizhi.sim.model;

/**
 * 小车的一次停靠。
 *
 * @param carrier 装货时为要装的载具车；卸货时卸的是车上那辆
 */
public record RailStop(RailStation station, Action action, Carrier carrier) {
    /** PAUSE 只停靠，不装也不卸。 */
    public enum Action { LOAD, UNLOAD, PAUSE }
}
