package com.lizhi.sim.workload;

/** 一次换批的时间计划，由随机生成或回放得到。与调度算法无关，不同算法面对同一批作业。 */
public record ChangeoverPlan(String machine, double announceTime, double predictedStop, double actualStop) {
}
