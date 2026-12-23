package com.lizhi.sim.model;

/**
 * 搬运的起点、终点或交接点。
 *
 * @param floor 1 或 2
 * @param cell  该层地图上的格号
 */
public record Location(String workshop, int floor, Kind kind, int cell) {

    public enum Kind {
        /** 机台工位或一楼取送点。 */
        WORKSTATION,
        /** 升降机口 U。 */
        LIFT_DOOR,
        /** 二楼天轨接驳点 H，与本车间天轨站 S 对应。 */
        RAIL_HANDOVER
    }

    public String mapId() {
        return workshop + "-" + floor + "F";
    }
}
