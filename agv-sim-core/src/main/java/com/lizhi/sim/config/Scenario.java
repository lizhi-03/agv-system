package com.lizhi.sim.config;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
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

    @JsonIgnoreProperties("_note")
    public record Workload(String mode, String replayFile, double changeoverRatePerHour, double announceLead,
                           Distribution stopPredictionError, double unloadTime, double doffTime,
                           double changeoverBaseTime) {
    }

    @JsonIgnoreProperties("_note")
    public record Disturbance(double railCarMtbf, double agvMtbf, double liftMtbf,
                              @JsonProperty("insertRatePerHour") double insertRatePerHour) {
        boolean isOff() {
            return railCarMtbf == 0 && agvMtbf == 0 && liftMtbf == 0 && insertRatePerHour == 0;
        }
    }

    public Scenario {
        if (dt <= 0 || horizon <= 0) {
            throw new IllegalArgumentException("dt、horizon 必须为正");
        }
        if (disturbance != null && !disturbance.isOff()) {
            throw new IllegalArgumentException("扰动注入还没有实现，disturbance 各项须为 0");
        }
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
