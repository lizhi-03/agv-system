package com.lizhi.sim.model;

/** 升降机请求：把 carrier 从起点层升降机口缓冲送到目标层升降机口缓冲。 */
public record LiftRequest(Carrier carrier, HandoverBuffer from, HandoverBuffer to) {
}
