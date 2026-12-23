package com.lizhi.sim.metrics;

/**
 * 一次运行的指标，时间单位秒。利用率、空驶率剔除预热期。
 *
 * @param jobsReady          开机条件已满足的作业数，停机统计只算这些
 * @param downtimeTotal      Σ D_j
 * @param ontimeRate         按时到位率：3 车包覆料和 4 车空载具车全部在实际停机时刻或之前送到的作业比例，只算已停机的作业
 * @param railEmptyRatio     空车行驶距离 / 总行驶距离，含没有任务时的巡行
 * @param transportsWaiting  结束时排队等设备的搬运数；持续增长说明能力不够
 */
public record RunResult(int jobsAnnounced, int jobsStopped, int jobsReady,
                        double downtimeTotal, double downtimeMean, double downtimeMax, double ontimeRate,
                        int transportsReleased, int transportsDelivered, int transportsWaiting,
                        double railUtil, double railEmptyRatio, double agvUtil, double agvEmptyRatio,
                        double liftUtil, double liftUtilMax, int bufferPeak, int breakdowns, int collisions) {
}
