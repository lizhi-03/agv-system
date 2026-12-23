package com.lizhi.sim.model;

import com.lizhi.sim.config.Distribution;

/**
 * 天轨站，在车间二楼。
 *
 * @param s        沿运行方向的弧长（m），范围 [0, C)
 * @param handover 本站的二楼接驳点缓冲 B-HZx-2F-H
 */
public record RailStation(String id, String workshop, double s, HandoverBuffer handover,
                          Distribution dwellLoad, Distribution dwellUnload) {
}
