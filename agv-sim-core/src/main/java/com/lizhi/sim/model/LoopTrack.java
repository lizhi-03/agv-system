package com.lizhi.sim.model;

import java.util.List;

/** 天轨：单向回环。 */
public record LoopTrack(double length, double speed, double followDist, List<RailStation> stations) {

    public RailStation stationOf(String workshop) {
        return stations.stream().filter(st -> st.workshop().equals(workshop)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("没有车间 " + workshop + " 的天轨站"));
    }

    /** 沿运行方向从 a 到 b 的距离。 */
    public double distance(double a, double b) {
        return b >= a ? b - a : b + length - a;
    }
}
