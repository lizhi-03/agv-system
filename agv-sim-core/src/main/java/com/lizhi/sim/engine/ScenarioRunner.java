package com.lizhi.sim.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.lizhi.sim.alg.FcfsDispatcher;
import com.lizhi.sim.bound.BoundReport;
import com.lizhi.sim.config.FloorMapLoader;
import com.lizhi.sim.config.Scenario;
import com.lizhi.sim.metrics.RunResult;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** 命令行跑一次场景并打印指标：参数为场景文件、地图目录、可选的随机种子。 */
public final class ScenarioRunner {

    private ScenarioRunner() {
    }

    public static Simulator create(Path scenarioFile, Path mapDir, Long seed) throws IOException {
        Scenario sc = Scenario.load(scenarioFile);
        if (seed != null) {
            sc = sc.withSeed(seed);
        }
        return new Simulator(sc, FloorMapLoader.loadAll(mapDir, sc.floors().maps()), new FcfsDispatcher(),
                scenarioFile.toAbsolutePath().getParent());
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            System.err.println("用法：ScenarioRunner <场景 JSON> <地图目录> [种子]");
            System.exit(2);
        }
        Simulator sim = create(Path.of(args[0]), Path.of(args[1]), args.length > 2 ? Long.valueOf(args[2]) : null);
        long t0 = System.nanoTime();
        RunResult result = sim.run();
        System.err.printf("wall time %.1f s%n", (System.nanoTime() - t0) / 1e9);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metrics", result);
        out.put("bound", BoundReport.of(sim));
        System.out.println(new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(out));
    }
}
