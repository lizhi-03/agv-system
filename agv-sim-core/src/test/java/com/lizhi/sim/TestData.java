package com.lizhi.sim;

import com.lizhi.sim.config.FloorMapLoader;
import com.lizhi.sim.config.Scenario;
import com.lizhi.sim.model.FloorMap;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/** 单测直接用仓库里的 base.json 和 10 张地图（Maven 在模块目录下运行）。 */
public final class TestData {
    public static final Path MAPS = Path.of("../data/maps");
    public static final Path BASE = Path.of("../data/scenarios/base.json");

    private static Map<String, FloorMap> maps;

    private TestData() {
    }

    public static synchronized Map<String, FloorMap> maps() throws IOException {
        if (maps == null) {
            maps = FloorMapLoader.loadAll(MAPS, base().floors().maps());
        }
        return maps;
    }

    public static Scenario base() throws IOException {
        return Scenario.load(BASE);
    }

    public static Scenario disturbed(Scenario s, Scenario.Disturbance d) {
        return new Scenario(s.name(), s.seed(), s.horizon(), s.warmup(), s.dt(), s.replanPeriod(), s.rail(),
                s.lifts(), s.buffers(), s.floors(), s.workload(), d);
    }

    public static Scenario with(Scenario s, double horizon, double ratePerHour, String replayFile) {
        Scenario.Workload w = s.workload();
        return new Scenario(s.name(), s.seed(), horizon, s.warmup(), s.dt(), s.replanPeriod(), s.rail(), s.lifts(),
                s.buffers(), s.floors(),
                new Scenario.Workload(replayFile == null ? "random" : "replay", replayFile, ratePerHour,
                        w.announceLead(), w.stopPredictionError(), w.doffTime(),
                        w.changeoverBaseTime()), s.disturbance());
    }
}
