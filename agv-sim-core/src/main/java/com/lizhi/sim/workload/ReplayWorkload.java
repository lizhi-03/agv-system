package com.lizhi.sim.workload;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 回放：CSV 首行为 machine,announceTime,predictedStop,actualStop，时间为距仿真开始的秒数。 */
public final class ReplayWorkload {

    static final String HEADER = "machine,announceTime,predictedStop,actualStop";

    private ReplayWorkload() {
    }

    public static List<ChangeoverPlan> read(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file);
        if (lines.isEmpty() || !lines.get(0).strip().equals(HEADER)) {
            throw new IllegalArgumentException("回放文件首行应为 " + HEADER + "：" + file);
        }
        List<ChangeoverPlan> plans = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).isBlank()) {
                continue;
            }
            String[] f = lines.get(i).strip().split(",");
            if (f.length != 4) {
                throw new IllegalArgumentException(file + " 第 " + (i + 1) + " 行应有 4 列");
            }
            ChangeoverPlan p = new ChangeoverPlan(f[0], Double.parseDouble(f[1]), Double.parseDouble(f[2]),
                    Double.parseDouble(f[3]));
            if (p.actualStop() < p.announceTime()) {
                throw new IllegalArgumentException(file + " 第 " + (i + 1) + " 行实际停机早于预告");
            }
            plans.add(p);
        }
        plans.sort(Comparator.comparingDouble(ChangeoverPlan::announceTime));
        return plans;
    }
}
