"""车间 1 二楼（HZ1-2F）栅格 + 作业通道拓扑混合地图：从机台外框算作业通道中心线、入口、停靠点、W 映射，并做障碍校验。

只读现有地图 JSON，不改它；结果写成同名旁挂文件 <map>.aisles.json（另附校验报告和预览图）。

用法（在仓库根目录；规则和结果见 docs/devlog.md 2026-12-22 一节）：
    # 1) 只有地图 JSON：障碍校验只能用栅格代理（能发现可疑障碍，不能证明没有障碍）
    python scripts/hybrid_aisles.py --map data/maps/HZ1-2F.json --out-dir out/
    # 2) 有原始几何（推荐）：先在有 layout.dxf 的电脑上运行 export_floor_geometry.py 导出，再
    python scripts/hybrid_aisles.py --map data/maps/HZ1-2F.json --geometry HZ1-2F-raw-geometry.json --out-dir out/
    #    也接受 dwg2grid --export-geometry 的输出（data/maps/HZ1-2F.aisles.json 就是这样生成的，那份没有图层名和图块）
    # 3) 直接读 DXF（需要 ezdxf，DXF 较大时慢）
    python scripts/hybrid_aisles.py --map data/maps/HZ1-2F.json --dxf layout.dxf --config python-tools/dwg2grid/configs/HZ1-2F.yaml --out-dir out/

参数来源见 README / devlog 草稿：AGV 宽 0.5 m、单侧余量 0.15 m、停靠点 3/9/15 m 为用户给定（2026-12-19），
其余由机台外框和栅格参数算出。
"""
import argparse
import hashlib
import json
import math
from collections import deque
from pathlib import Path

import shapely as sh
from shapely.geometry import LineString, Point, Polygon, box

EPS = 1e-6


# ---------------------------------------------------------------- 栅格工具
def bfs(B, start):
    H, W = len(B), len(B[0])
    seen = {start}
    q = deque([start])
    while q:
        x, y = q.popleft()
        for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
            if 0 <= nx < W and 0 <= ny < H and not B[ny][nx] and (nx, ny) not in seen:
                seen.add((nx, ny))
                q.append((nx, ny))
    return seen


def cell_center(i, j, c):
    return ((i + 0.5) * c, (j + 0.5) * c)


# ---------------------------------------------------------------- 原始几何读取
def load_raw_geometry(path, ignore_layers):
    """读 export_floor_geometry.py 的输出，或 dwg2grid --export-geometry 的输出。返回 [(geom, info)]。"""
    data = json.loads(Path(path).read_text(encoding="utf8"))
    items = []
    if isinstance(data, dict) and data.get("schema") == "floor-raw-geometry/1":
        for k, e in enumerate(data["entities"]):
            if e["layer"] in ignore_layers or e["type"] == "INSERT_FAILED":
                continue
            pts = [tuple(p) for p in e["pts"]]
            if e.get("closed") and len(pts) >= 3:
                if pts[0] != pts[-1]:
                    pts.append(pts[0])
                ring = LineString(pts)
                poly = Polygon(pts) if len(pts) >= 4 else None
                # 小的闭合轮廓（柱子、设备块，< 4 m²）当实心；大的（房间、外框）只取边线
                g = poly if (poly is not None and poly.is_valid and poly.area < 4.0) else ring
            else:
                g = LineString(pts)
            items.append((g, dict(src="raw", idx=k, layer=e["layer"], type=e["type"], block=e.get("block", ""))))
        failed = [e for e in data["entities"] if e["type"] == "INSERT_FAILED"]
        return items, dict(kind="raw", file=Path(path).name, entities=len(data["entities"]), used=len(items),
                           insert_failed=len(failed), layer_counts=data.get("layer_counts"))
    # dwg2grid 的 features 列表：["machine",[a,b,c,d]] / ["line",pts] / ...
    for k, (kind, v) in enumerate(data):
        if kind == "rail_lift":
            continue
        g = LineString(v) if kind == "line" else box(*v)
        items.append((g, dict(src="dwg2grid", idx=k, layer=kind, type=kind, block="")))
    return items, dict(kind="dwg2grid-features", file=Path(path).name, used=len(items),
                       note="只含 dwg2grid 已映射的图层，未展开嵌套图块")


def load_from_dxf(dxf, config, ignore_layers, tmp_out):
    import subprocess, sys
    here = Path(__file__).parent
    subprocess.run([sys.executable, str(here / "export_floor_geometry.py"), "--dxf", str(dxf), "--config", str(config),
                    "--out", str(tmp_out)], check=True)
    return load_raw_geometry(tmp_out, ignore_layers)


# ---------------------------------------------------------------- 主计算
def build(m, args, geom_items, geom_meta):
    B = m["blocked"]
    c = m["cellSize"]
    W, H = m["width"], m["height"]
    inflate = m["inflate_m"]
    agv_w, margin = args.agv_width, args.margin
    half_need = agv_w / 2 + margin  # 车身半宽 + 单侧余量 = 中心线到障碍的最小距离
    extent = box(0, 0, W * c, H * c)
    machines = {mm["id"]: mm for mm in m["machines"]}
    mboxes = {k: box(*v["bounds_m"]) for k, v in machines.items()}
    st = {s["id"]: s for s in m["stations"]}
    lift = next(s for s in m["stations"] if s["type"] == "liftDoor")
    reach = bfs(B, (lift["x"], lift["y"]))

    # 栅格代理：被封锁、但离机台外框/楼层外框/升降机候选外框都超过 inflate 的格，说明附近有别的障碍（墙、柱、小房间等）
    known = [*mboxes.values(), extent.boundary]
    for r in m.get("references", []):
        if "bounds_m" in r:
            known.append(box(*r["bounds_m"]))
    known_u = sh.union_all(known)
    sh.prepare(known_u)
    unexplained = set()
    for j in range(H):
        for i in range(W):
            if B[j][i]:
                p = Point(cell_center(i, j, c))
                if known_u.distance(p) > inflate + 1e-4:
                    unexplained.add((i, j))

    geom_u = None
    if geom_items:
        geom_u = sh.STRtree([g for g, _ in geom_items])

    # 按排分组（同一 y 范围的机台为一排），排内按 x 排序，相邻两台之间为一条过道
    rows = {}
    for mm in m["machines"]:
        b = mm["bounds_m"]
        if b[2] - b[0] > b[3] - b[1]:
            continue  # 横放机台不在本规则内（HZ1-2F 没有）
        rows.setdefault((round(b[1], 2), round(b[3], 2)), []).append(mm)
    ymid = (max(k[1] for k in rows) + min(k[0] for k in rows)) / 2

    aisles, nonstd = [], []
    for (ry0, ry1), ms in sorted(rows.items(), key=lambda kv: -kv[0][0]):
        ms.sort(key=lambda v: v["bounds_m"][0])
        north = (ry0 + ry1) / 2 > ymid
        rowname = "N" if north else "S"
        for a, b in zip(ms, ms[1:]):
            ax0, ay0, ax1, ay1 = a["bounds_m"]
            bx0, by0, bx1, by1 = b["bounds_m"]
            gap = bx0 - ax1
            if abs(gap - args.std_gap) > args.gap_tol:
                nonstd.append(dict(left=a["id"], right=b["id"], gap_m=round(gap, 4),
                                   note="非标准间距，不建作业通道，按栅格主网处理"))
                continue
            xc = (ax1 + bx0) / 2
            y_lo, y_hi = max(ay0, by0), min(ay1, by1)
            L = y_hi - y_lo
            # 主通道端 / 远端
            main_y, far_y = (y_lo, y_hi) if north else (y_hi, y_lo)
            out_main = -1 if north else 1  # 从主通道端往外走的 y 方向
            start_y = main_y if args.start_end == "main" else far_y
            dirn = (1 if start_y == y_lo else -1)
            aid = f"A-{rowname}-{a['id']}-{b['id']}"
            corridor = box(xc - half_need, y_lo, xc + half_need, y_hi)

            # 入口：沿中心线所在格列，从机台端往外找第一个“升降机口可达”的格
            def find_entry(end_y, out):
                ci = int(math.floor(xc / c))
                j0 = int(math.floor(end_y / c))
                for k in range(0, args.entry_search + 1):
                    j = j0 + out * k
                    if not (0 <= j < H):
                        break
                    if (ci, j) in reach:
                        cx, cy = cell_center(ci, j, c)
                        if (cy - end_y) * out <= 0:
                            continue
                        # 连接段：先沿中心线从机台端直出到入口格所在行，再在主通道/走廊里横移到格心（不斜切机台角）
                        link = LineString([(xc, end_y), (xc, cy), (cx, cy)]) if abs(cx - xc) > EPS else LineString([(xc, end_y), (cx, cy)])
                        # 连接段经过的格里，有没有“不是机台膨胀造成的”封锁格（机台端部本来就在膨胀区内，不算）
                        passed = [(i2, j2) for (i2, j2) in cells_near(link, c, W, H, 0.0) if (i2, j2) in unexplained]
                        return dict(cell=dict(x=ci, y=j), cell_center_m=[round(cx, 4), round(cy, 4)],
                                    xy_m=[round(xc, 5), round(end_y, 5)], link_length_m=round(link.length, 4),
                                    unexplained_cells_on_link=[list(p) for p in passed], link=link, cells_skipped=k)
                return None

            e_main = find_entry(main_y, out_main)
            e_far = find_entry(far_y, -out_main)

            def check(region, label):
                """返回 (原始几何冲突列表 or None, 栅格代理可疑格列表)。"""
                proxy = sorted(p for p in unexplained
                               if region.buffer(inflate).contains(Point(cell_center(p[0], p[1], c))))
                conf = None
                if geom_u is not None:
                    conf = []
                    for k in geom_u.query(region):
                        g, info = geom_items[int(k)]
                        if g.intersects(region):
                            inter = g.intersection(region)
                            yb = inter.bounds
                            conf.append(dict(where=label, layer=info["layer"], type=info["type"], block=info["block"],
                                             idx=info["idx"], y_range_m=[round(yb[1], 3), round(yb[3], 3)],
                                             dist_to_centerline_m=round(LineString([(xc, y_lo), (xc, y_hi)]).distance(g), 4)))
                return conf, [list(p) for p in proxy]

            res = {}
            conf_in, proxy_in = check(corridor, "通道内")
            res["inside"] = dict(conflicts=conf_in, grid_suspect_cells=proxy_in)
            for name, e in (("main", e_main), ("far", e_far)):
                if e is None:
                    res[name] = dict(entry=None)
                    continue
                region = e["link"].buffer(half_need, cap_style="flat", join_style="mitre") if e["link"].length > EPS else Point(e["xy_m"]).buffer(half_need)
                conf, proxy = check(region, "入口连接段(%s)" % ("主通道端" if name == "main" else "远端"))
                res[name] = dict(entry=e, conflicts=conf, grid_suspect_cells=proxy)

            # 端口校验（不依赖栅格可达）：机台端往外 1.0 m、半宽 0.4 m 的矩形里有没有原始几何
            for nm, end_y, out in (("main", main_y, out_main), ("far", far_y, -out_main)):
                rect = box(xc - half_need, min(end_y, end_y + out * args.mouth_depth), xc + half_need, max(end_y, end_y + out * args.mouth_depth))
                conf, proxy = check(rect, "端口外 %.1f m(%s)" % (args.mouth_depth, "主通道端" if nm == "main" else "远端"))
                res[nm]["mouth"] = dict(conflicts=conf, grid_suspect_cells=proxy)
            # 实际净空：中心线到原始几何（不含两侧机台外框以外的任何东西）的最小距离
            cl = LineString([(xc, y_lo), (xc, y_hi)])
            clear_machine = min(cl.distance(mboxes[a["id"]]), cl.distance(mboxes[b["id"]]))
            clear_geom = None
            if geom_items:
                near = [geom_items[int(k)][0] for k in geom_u.query(cl.buffer(2.0))]
                ds = [cl.distance(g) for g in near]
                clear_geom = round(min(ds), 4) if ds else None

            # 判定
            def ok(part):
                if part.get("entry") is None and "entry" in part:
                    return False
                if geom_u is not None:
                    return not part["conflicts"]
                return not part["grid_suspect_cells"]

            def grid_clear(part):
                return part.get("entry") is not None and not part["entry"]["unexplained_cells_on_link"] \
                    and not part["grid_suspect_cells"]
            inside_ok = ok(res["inside"])
            def mouth_ok(part):
                mo = part.get("mouth") or {}
                return not mo.get("conflicts") if geom_u is not None else True
            main_ok = res["main"].get("entry") is not None and ok(res["main"]) and mouth_ok(res["main"]) and (geom_u is not None or grid_clear(res["main"]))
            far_ok = res["far"].get("entry") is not None and ok(res["far"]) and mouth_ok(res["far"]) and (geom_u is not None or grid_clear(res["far"]))
            # 有原始几何时，再和栅格对一遍：几何说没冲突、栅格却有“非机台膨胀”的封锁格 → 交人工复核（可能是 dwg2grid 映射了、导出里被忽略的图层，或反过来）
            mismatch = []
            if geom_u is not None:
                for nm in ("inside", "main", "far"):
                    part = res[nm]
                    if part.get("entry", True) is not None and not part.get("conflicts") and part.get("grid_suspect_cells"):
                        # 栅格可疑格若在原始几何 inflate 范围内能找到来源（墙在通道外、但离格心 ≤ 0.4 m），就不算对不上
                        left = [q for q in part["grid_suspect_cells"]
                                if all(geom_items[int(k)][0].distance(Point(cell_center(q[0], q[1], c))) > inflate + 1e-4
                                       for k in geom_u.query(Point(cell_center(q[0], q[1], c)).buffer(inflate + 0.01)))]
                        part["grid_suspect_explained_by_geometry"] = not left
                        if left:
                            mismatch.append(nm)
            if geom_u is not None:
                basis = "原始几何"
            else:
                basis = "栅格代理（未读原始几何）"
            if inside_ok and main_ok:
                status, entry_side = "pass", "main"
            elif inside_ok and far_ok:
                status, entry_side = "pass_far_entry", "far"
            else:
                status, entry_side = ("fail" if geom_u is not None else "suspect"), None
            if geom_u is not None and status.startswith("pass") and (
                    "inside" in mismatch or (entry_side and entry_side in mismatch)):
                status = "review"  # 原始几何通过但栅格有异常，人工看
            if geom_u is None and status.startswith("pass"):
                status = status.replace("pass", "grid_ok")  # 栅格没看到异常，不等于原始几何通过

            stops = []
            for k, off in enumerate(args.stops, 1):
                y = start_y + dirn * off
                ok_len = off <= L + EPS
                stops.append(dict(id=f"{aid}-P{k}", offset_from_start_m=off, xy_m=[round(xc, 5), round(y, 5)],
                                  valid=ok_len))
            entry = res[entry_side]["entry"] if entry_side else None
            if entry:
                for s in stops:
                    s["depth_from_entry_m"] = round(abs(s["xy_m"][1] - entry["xy_m"][1]), 4)
            inside_cells = [[i, j] for j in range(H) for i in range(W)
                            if not B[j][i] and corridor.contains(Point(cell_center(i, j, c)))
                            and abs(cell_center(i, j, c)[0] - xc) < gap / 2]
            aisles.append(dict(
                id=aid, row="north" if north else "south", left=a["id"], right=b["id"],
                gap_m=round(gap, 5),
                centerline=dict(x_m=round(xc, 5), y0_m=round(y_lo, 5), y1_m=round(y_hi, 5), length_m=round(L, 4)),
                start_end=args.start_end, start_y_m=round(start_y, 5),
                clearance=dict(required_m=round(half_need, 4), to_flanking_machines_m=round(clear_machine, 5),
                               nearest_geometry_to_centerline_m=clear_geom,
                               note="nearest_geometry 含两端口外的墙线，只作参考；是否冲突看 inside/entry 的 conflicts"),
                grid_geometry_mismatch=mismatch,
                entry_side=entry_side,
                entry=None if not entry else dict(id=f"{aid}-E", xy_m=entry["xy_m"], grid_cell=entry["cell"],
                                                  link_length_m=entry["link_length_m"]),
                entry_main=strip(res["main"]), entry_far=strip(res["far"]),
                inside=res["inside"],
                stops=stops, stops_applicable=all(s["valid"] for s in stops),
                resource=dict(id=f"HZ1-2F/{aid}", capacity=1, policy="exclusive",
                              covers="中心线全长 + 入口连接段"),
                motion=dict(enter="forward", exit="reverse", u_turn_inside=False, overtaking=False),
                grid_cells_inside=inside_cells,
                status=status, basis=basis,
            ))
    # W 映射
    by_machine = {}
    for ai in aisles:
        by_machine.setdefault(ai["left"], []).append(dict(aisle=ai["id"], side="east"))
        by_machine.setdefault(ai["right"], []).append(dict(aisle=ai["id"], side="west"))
    wmap = {}
    for mid, mm in machines.items():
        s = st.get(mid)
        wmap[mid] = dict(station=None if not s else dict(x=s["x"], y=s["y"], note=s.get("note")),
                         aisles=sorted(by_machine.get(mid, []), key=lambda d: d["side"]),
                         default_aisle=None,
                         note="两侧过道哪一侧上下料未确认，default_aisle 暂空" if len(by_machine.get(mid, [])) == 2 else
                         ("只有一侧是标准过道" if by_machine.get(mid) else "两侧都不是标准过道，用栅格工位"))
    return aisles, nonstd, wmap, len(unexplained)


def strip(part):
    out = {k: v for k, v in part.items() if k != "entry"}
    e = part.get("entry")
    if e:
        out["entry"] = {k: v for k, v in e.items() if k != "link"}
    else:
        out["entry"] = None
    return out


def cells_near(geom, c, W, H, r):
    x0, y0, x1, y1 = geom.bounds
    res = []
    for j in range(max(0, int(y0 / c) - 1), min(H, int(y1 / c) + 2)):
        for i in range(max(0, int(x0 / c) - 1), min(W, int(x1 / c) + 2)):
            if box(i * c, j * c, (i + 1) * c, (j + 1) * c).buffer(r).intersects(geom):
                # 端点所在格（起点格自身是可走格）不算
                res.append((i, j))
    return res


# ---------------------------------------------------------------- 预览图
def draw(m, aisles, path, focus=None, scale=8):
    from PIL import Image, ImageDraw
    B = m["blocked"]; c = m["cellSize"]; W, H = m["width"], m["height"]
    img = Image.new("RGB", (W * scale, H * scale), "white")
    d = ImageDraw.Draw(img)
    P = lambda x, y: (x / c * scale, (H - y / c) * scale)
    for j in range(H):
        for i in range(W):
            if B[j][i]:
                d.rectangle([i * scale, (H - 1 - j) * scale, (i + 1) * scale - 1, (H - j) * scale - 1], fill=(200, 200, 200))
    for mm in m["machines"]:
        a, b_, cc, dd = mm["bounds_m"]
        d.rectangle([*P(a, dd), *P(cc, b_)], outline=(90, 90, 90))
    col = {"pass": (0, 150, 0), "pass_far_entry": (0, 110, 200), "grid_ok": (0, 150, 0), "grid_ok_far_entry": (0, 110, 200),
           "fail": (220, 0, 0), "suspect": (230, 120, 0), "review": (200, 0, 200)}
    for ai in aisles:
        cl = ai["centerline"]
        d.line([P(cl["x_m"], cl["y0_m"]), P(cl["x_m"], cl["y1_m"])], fill=col[ai["status"]], width=2)
        for s in ai["stops"]:
            x, y = P(*s["xy_m"]); d.ellipse([x - 2, y - 2, x + 2, y + 2], fill=(120, 0, 160))
        if ai["entry"]:
            x, y = P(*ai["entry"]["xy_m"]); d.rectangle([x - 3, y - 3, x + 3, y + 3], outline=(0, 0, 0))
    for s in m["stations"]:
        x, y = (s["x"] + 0.5) * scale, (H - s["y"] - 0.5) * scale
        d.rectangle([x - 2, y - 2, x + 2, y + 2], fill=(0, 0, 255))
    if focus:
        x0, y0, x1, y1 = focus
        img = img.crop((int(x0 / c * scale), int((H - y1 / c) * scale), int(x1 / c * scale), int((H - y0 / c) * scale)))
        img = img.resize((img.width * 2, img.height * 2), Image.Resampling.NEAREST)
    img.save(path)


# ---------------------------------------------------------------- 入口
def main():
    p = argparse.ArgumentParser()
    p.add_argument("--map", type=Path, required=True)
    p.add_argument("--geometry", type=Path, help="export_floor_geometry.py 输出，或 dwg2grid --export-geometry 输出")
    p.add_argument("--dxf", type=Path)
    p.add_argument("--config", type=Path)
    p.add_argument("--ignore-layers", default="", help="逗号分隔，不当障碍的图层（如天轨线图层）")
    p.add_argument("--agv-width", type=float, default=0.5)
    p.add_argument("--margin", type=float, default=0.15)
    p.add_argument("--std-gap", type=float, default=0.85)
    p.add_argument("--gap-tol", type=float, default=0.005)
    p.add_argument("--stops", default="3,9,15")
    p.add_argument("--start-end", choices=["main", "far"], default="main",
                   help="“设备起始端”取机台靠主通道一端(main)还是另一端(far)，待确认")
    p.add_argument("--entry-search", type=int, default=4, help="从机台端往外找入口格的最大格数")
    p.add_argument("--mouth-depth", type=float, default=1.0, help="端口校验：从机台端往外检查的深度（米）")
    p.add_argument("--focus", default="W1-W2,W53-W54,W54-W55,W105-W106,W106-W107")
    p.add_argument("--out-dir", type=Path, default=Path("."))
    a = p.parse_args()
    a.stops = [float(s) for s in a.stops.split(",")]
    ign = {s for s in a.ignore_layers.split(",") if s}
    m = json.loads(a.map.read_text(encoding="utf8"))
    a.out_dir.mkdir(parents=True, exist_ok=True)
    items, meta = [], dict(kind="none", note="未提供原始几何，障碍校验只用栅格代理")
    if a.geometry:
        items, meta = load_raw_geometry(a.geometry, ign)
    elif a.dxf:
        items, meta = load_from_dxf(a.dxf, a.config, ign, a.out_dir / f"{m['mapName']}-raw-geometry.json")
    aisles, nonstd, wmap, n_unexp = build(m, a, items, meta)

    focus_ids = set()
    for pair in a.focus.split(","):
        l, r = pair.split("-")
        focus_ids |= {ai["id"] for ai in aisles if ai["left"] == l and ai["right"] == r}
    sha = hashlib.sha256(a.map.read_bytes()).hexdigest()
    out = dict(
        schema="agv-hybrid-aisles/1", mapName=m["mapName"],
        baseMap=dict(file=a.map.name, sha256=sha, width=m["width"], height=m["height"], cellSize=m["cellSize"],
                     inflate_m=m["inflate_m"], origin=m.get("origin")),
        params=dict(agv_width_m=a.agv_width, side_margin_m=a.margin, required_half_clear_m=a.agv_width / 2 + a.margin,
                    std_gap_m=a.std_gap, stop_offsets_m=a.stops, start_end=a.start_end,
                    grid_moves="4-neighbour + wait", aisle_policy="exclusive, capacity 1, forward-in reverse-out, no U-turn"),
        geometry=meta, grid_unexplained_blocked_cells=n_unexp,
        aisles=aisles, nonStandardGaps=nonstd, workstations=wmap,
    )
    name = m["mapName"]
    (a.out_dir / f"{name}.aisles.json").write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf8")
    # 汇总
    from collections import Counter
    cnt = Counter(ai["status"] for ai in aisles)
    summ = dict(map=name, aisles=len(aisles), status=dict(cnt), nonstandard=nonstd,
                stops_not_applicable=[ai["id"] for ai in aisles if not ai["stops_applicable"]],
                grid_continuous=[ai["id"] for ai in aisles if ai["grid_cells_inside"]
                                 and len(ai["grid_cells_inside"]) >= int(ai["centerline"]["length_m"] / m["cellSize"])],
                focus={ai["id"]: dict(status=ai["status"], entry_side=ai["entry_side"],
                                      main=dict(entry=ai["entry_main"]["entry"], suspect=ai["entry_main"].get("grid_suspect_cells"),
                                                conflicts=ai["entry_main"].get("conflicts")),
                                      far=dict(entry=ai["entry_far"]["entry"], suspect=ai["entry_far"].get("grid_suspect_cells"),
                                               conflicts=ai["entry_far"].get("conflicts")),
                                      inside_suspect=ai["inside"]["grid_suspect_cells"],
                                      inside_conflicts=ai["inside"]["conflicts"])
                       for ai in aisles if ai["id"] in focus_ids},
                problem_aisles=[dict(id=ai["id"], status=ai["status"]) for ai in aisles if ai["status"] not in ("pass", "grid_ok")],
                geometry=meta)
    (a.out_dir / f"{name}.aisles-check.json").write_text(json.dumps(summ, ensure_ascii=False, indent=1), encoding="utf8")
    draw(m, aisles, a.out_dir / f"{name}.aisles.png")
    draw(m, aisles, a.out_dir / f"{name}.aisles-west.png", focus=(0, 18, 20, 46))
    draw(m, aisles, a.out_dir / f"{name}.aisles-east.png", focus=(110, 0, 128, 46))
    print(json.dumps(dict(aisles=len(aisles), status=dict(cnt), nonstandard=len(nonstd), geometry=meta["kind"]), ensure_ascii=False))


if __name__ == "__main__":
    main()
