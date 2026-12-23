package com.lizhi.sim.config;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** 场景配置，对应 data/scenarios/*.json。时间单位秒，长度单位米。 */
@JsonIgnoreProperties("_note")
public record Scenario(String name, long seed, double horizon, double warmup, double dt, double replanPeriod,
                       Rail rail, Lifts lifts, Buffers buffers, Floors floors, Workload workload,
                       Disturbance disturbance) {

    @JsonIgnoreProperties("_note")
    public record Rail(double length, double speed, double followDist, int cars, List<Station> stations,
                       Distribution dwell) {
    }

    public record Station(String id, String workshop, double s, List<String> depot) {
    }

    @JsonIgnoreProperties("_note")
    public record Lifts(Distribution transferTime, int capacity) {
    }

    /** perWorkshop 只作说明，每车间固定建 1F-L、2F-L、2F-H 三个。 */
    @JsonIgnoreProperties("_note")
    public record Buffers(int capacity, List<String> perWorkshop) {
    }

    @JsonIgnoreProperties("_note")
    public record Floors(List<String> maps, int agvPerFloor, double agvSpeedCellsPerSec, Distribution loadUnload) {
    }

    /** doffTime 为落纱时长，从停机时刻起算。 */
    @JsonIgnoreProperties({"_note", "_doffNote"})
    public record Workload(String mode, String replayFile, double changeoverRatePerHour, double announceLead,
                           Distribution stopPredictionError, double doffTime,
                           double changeoverBaseTime) {
    }

    /**
     * 扰动。各项为 0 表示关闭。开启某类故障必须同时给平均维修时长 Mttr，开启插单必须给提前量 insertLead，
     * 没有默认值。
     *
     * @param insertLead               插单从预告到预计停机的时间（s）
     * @param predictionUpdateInterval 预计停机时刻的滚动更新间隔（s）
     */
    @JsonIgnoreProperties("_note")
    public record Disturbance(double railCarMtbf, double railCarMttr, double agvMtbf, double agvMttr,
                              double liftMtbf, double liftMttr, double insertRatePerHour, double insertLead,
                              double predictionUpdateInterval) {

        public static final Disturbance OFF = new Disturbance(0, 0, 0, 0, 0, 0, 0, 0, 0);

        public Disturbance {
            requirePair(railCarMtbf, railCarMttr, "railCarMtbf", "railCarMttr");
            requirePair(agvMtbf, agvMttr, "agvMtbf", "agvMttr");
            requirePair(liftMtbf, liftMttr, "liftMtbf", "liftMttr");
            requirePair(insertRatePerHour, insertLead, "insertRatePerHour", "insertLead");
            if (predictionUpdateInterval < 0) {
                throw new IllegalArgumentException("predictionUpdateInterval 不能为负");
            }
        }

        private static void requirePair(double on, double needed, String onName, String neededName) {
            if (on < 0 || (on > 0 && needed <= 0)) {
                throw new IllegalArgumentException(onName + " 大于 0 时必须同时给出 " + neededName);
            }
        }
    }

    public Scenario {
        if (dt <= 0 || horizon <= 0) {
            throw new IllegalArgumentException("dt、horizon 必须为正");
        }
        disturbance = disturbance == null ? Disturbance.OFF : disturbance;
    }

    public static Scenario load(Path file) throws IOException {
        return new ObjectMapper().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .readValue(file.toFile(), Scenario.class);
    }

    public Scenario withSeed(long newSeed) {
        return new Scenario(name, newSeed, horizon, warmup, dt, replanPeriod, rail, lifts, buffers, floors, workload,
                disturbance);
    }
}
