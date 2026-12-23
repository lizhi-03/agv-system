package com.lizhi.sim.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lizhi.sim.model.FloorMap;
import com.lizhi.sim.model.Material;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 读 data/maps/HZx-yF.json。 */
public final class FloorMapLoader {

    private static final Map<String, Material> DEPOT_NAMES = Map.of(
            "包覆料取货点", Material.BAOFU_LIAO,
            "空包覆管还回点", Material.KONG_GUAN,
            "空载具车取货点", Material.KONG_ZAIJU,
            "包覆纱送达点", Material.BAOFU_SHA);

    private FloorMapLoader() {
    }

    public static Map<String, FloorMap> loadAll(Path dir, List<String> ids) throws IOException {
        Map<String, FloorMap> maps = new LinkedHashMap<>();
        for (String id : ids) {
            maps.put(id, load(dir.resolve(id + ".json")));
        }
        return maps;
    }

    public static FloorMap load(Path file) throws IOException {
        JsonNode root = new ObjectMapper().readTree(file.toFile());
        String id = root.required("mapName").asText();
        int width = root.required("width").asInt();
        int height = root.required("height").asInt();
        boolean[] blocked = new boolean[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                blocked[y * width + x] = root.required("blocked").get(y).get(x).asInt() != 0;
            }
        }
        Map<String, Integer> workstations = new LinkedHashMap<>();
        Map<Material, Integer> depots = new EnumMap<>(Material.class);
        List<Integer> parking = new ArrayList<>();
        int liftDoor = -1;
        int handover = -1;
        for (JsonNode st : root.required("stations")) {
            int cell = st.required("y").asInt() * width + st.required("x").asInt();
            if (blocked[cell]) {
                throw new IllegalArgumentException(id + " 的站点 " + st.required("id").asText() + " 落在障碍格上");
            }
            switch (st.required("type").asText()) {
                case "workstation" -> {
                    Material depot = DEPOT_NAMES.get(st.path("name").asText());
                    if (depot != null) {
                        depots.put(depot, cell);
                    } else {
                        workstations.put(st.required("id").asText(), cell);
                    }
                }
                case "liftDoor" -> liftDoor = cell;
                case "handover" -> handover = cell;
                case "parking" -> parking.add(cell);
                default -> throw new IllegalArgumentException(id + " 有不认识的站点类型 " + st.get("type"));
            }
        }
        if (liftDoor < 0 || (id.endsWith("2F") && handover < 0)) {
            throw new IllegalArgumentException(id + " 没有标升降机口或接驳点");
        }
        List<FloorMap.Passage> passages = new ArrayList<>();
        for (JsonNode p : root.path("narrowPassages")) {
            passages.add(new FloorMap.Passage(p.required("id").asText(), p.required("x0").asInt(),
                    p.required("x1").asInt(), p.required("y0").asInt(), p.required("y1").asInt()));
        }
        return new FloorMap(id, width, height, blocked, workstations, depots, liftDoor, handover, parking, passages);
    }
}
