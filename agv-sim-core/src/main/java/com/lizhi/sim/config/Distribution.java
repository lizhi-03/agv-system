package com.lizhi.sim.config;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.SplittableRandom;

/**
 * 可取样的分布，对应场景 JSON 里的 {@code {"dist": ...}}。
 * 支持 const（value）、normal（mu、sigma）、lognormal（mu、sigma 为对数的均值和标准差）。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Distribution(String dist, Double value, Double mu, Double sigma) {

    public Distribution {
        boolean ok = switch (dist == null ? "" : dist) {
            case "const" -> value != null;
            case "normal", "lognormal" -> mu != null && sigma != null && sigma >= 0;
            default -> throw new IllegalArgumentException("不支持的分布：" + dist);
        };
        if (!ok) {
            throw new IllegalArgumentException("分布 " + dist + " 缺少参数或参数不合法");
        }
    }

    public static Distribution constant(double value) {
        return new Distribution("const", value, null, null);
    }

    public double sample(SplittableRandom random) {
        return switch (dist) {
            case "const" -> value;
            case "normal" -> mu + sigma * random.nextGaussian();
            default -> Math.exp(mu + sigma * random.nextGaussian());
        };
    }

    public double mean() {
        return switch (dist) {
            case "const" -> value;
            case "normal" -> mu;
            default -> Math.exp(mu + sigma * sigma / 2);
        };
    }

    /** 取时长：负值按 0 算。 */
    public double sampleDuration(SplittableRandom random) {
        return Math.max(0, sample(random));
    }
}
