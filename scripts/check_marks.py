"""检查 10 张楼层地图的标注数量和连通性（maps-howto/02 第六节，按现在的标注规则补全）。

用法：python scripts/check_marks.py [地图目录]，默认 data/maps/。
检查两种连通性：
  A. 站点格当作可走（02 文档原脚本的口径）；
  B. 站点格当作障碍（现有后端 A* 的口径），要求每个站点至少有一个邻格能从升降机口走到。
另外检查（审查意见第 6 条补充）：cellSize/膨胀一致、blocked 与 obstacles 一致、同车间一二楼尺寸和升降机口一致、
停靠位间距、主通道净宽、二楼接驳点与天轨提升机图块位置一致。已确认保留的例外记为"注意"，不算失败。
"""
import json, sys, pathlib, collections
from collections import deque

NAMES = ["HZ1-1F", "HZ1-2F", "HZ2-1F", "HZ2-2F", "HZ3-1F", "HZ3-2F",
         "HZ4-1F", "HZ4-2F", "HZ5-1F", "HZ5-2F"]
# 1F 的 HZ1/HZ2 没有包覆机：工位是 2 个取送点
POINT_FLOORS = {"HZ1-1F", "HZ2-1F"}
CELL, INFLATE = 0.5, 0.4
PARKING_MIN_GAP = 4      # 停靠位两两曼哈顿距离至少 4 格（2 m）
AISLE_MIN = 2            # 主通道柱位处至少 2 格（02 文档：主通道宽度至少 2 格）
# 已确认的例外（devlog）：HZ5 两层主通道柱位处只剩 2 格（1 m），保留真实结构，必须登记为互斥窄通道（narrowPassages）
AISLE_ACCEPTED = {"HZ5-1F", "HZ5-2F"}
# 复查意见：HZ1-2F、HZ4-2F 东端两条 3 格宽支路登记为互斥窄通道
# 12-22：HZ1-2F 北支路（封闭房间，无工位）取消登记，只剩南支路 1 条
BRANCH_MUTEX_MAPS = {"HZ1-2F": 1, "HZ4-2F": 2}
RAIL_BLOCK_DX = 1.19     # 天轨站图块 B1194 中心相对基点向东 1.19 m（图块范围 -1.19…3.58 m）
# 已确认暂不标注的工位（devlog：HZ5-2F 西头 6 台，待现场确认）
PENDING = {"HZ5-2F": {"W1", "W2", "W3", "W43", "W44", "W45"}}


def bfs(W, H, blocked, start):
    seen, q = {start}, deque([start])
    while q:
        x, y = q.popleft()
        for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
            if 0 <= nx < W and 0 <= ny < H and (nx, ny) not in blocked and (nx, ny) not in seen:
                seen.add((nx, ny)); q.append((nx, ny))
    return seen


def check(path, n):
    m = json.loads(path.read_text(encoding="utf-8"))
    W, H = m["width"], m["height"]
    blocked = {(o["x"], o["y"]) for o in m["obstacles"]}
    st = m["stations"]
    cnt = collections.Counter(s["type"] for s in st)
    problems, notes = [], []
    if cnt["liftDoor"] != 1: problems.append(f"升降机口 {cnt['liftDoor']} 个")
    if cnt["parking"] < 3: problems.append(f"停靠位只有 {cnt['parking']} 个")
    if n.endswith("2F") and cnt["handover"] == 0: problems.append("二楼没有接驳点")
    if n.endswith("1F") and cnt["handover"] > 0: problems.append("一楼标了接驳点")
    ws = {s["id"] for s in st if s["type"] == "workstation"}
    if n in POINT_FLOORS:
        if len(ws) != 2: problems.append(f"取送点应为 2 个，实际 {len(ws)}")
    else:
        machines = {mm["id"] for mm in m.get("machines", [])}
        missing = machines - ws - PENDING.get(n, set())
        if missing: problems.append(f"机台缺工位: {sorted(missing)}")
        if PENDING.get(n): notes.append(f"待确认未标 {len(PENDING[n])}")
    cells = [(s["x"], s["y"]) for s in st]
    if len(set(cells)) != len(cells): problems.append("站点重叠")
    on_obs = [s["id"] for s in st if (s["x"], s["y"]) in blocked]
    if on_obs: problems.append(f"站点在障碍上: {on_obs}")
    lift = next((s for s in st if s["type"] == "liftDoor"), None)
    if lift:
        start = (lift["x"], lift["y"])
        seen = bfs(W, H, blocked, start)  # A
        lost = [s["id"] for s in st if (s["x"], s["y"]) not in seen]
        if lost: problems.append(f"A 走不到: {lost}")
        occ = set(cells) - {start}
        seen2 = bfs(W, H, blocked | occ, start)  # B
        lonely = [s["id"] for s in st if (s["x"], s["y"]) != start and not any(
            (s["x"] + a, s["y"] + b) in seen2 for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)))]
        if lonely: problems.append(f"B 站点当障碍后够不着: {lonely}")
        cut = len(seen) - len(occ) - len(seen2)
        if cut > 0: problems.append(f"B 站点切断了 {cut} 个可走格")
    flagged = [s["id"] for s in st if "note" in s and "建模假设" not in s["note"]]
    assumed = [s["id"] for s in st if "note" in s and "建模假设" in s["note"]]
    if flagged: notes.append(f"另一端待确认 {len(flagged)}")
    if assumed: notes.append(f"隔墙按远端上下料（建模假设）{len(assumed)}")
    # --- 补充检查 ---
    if m.get("cellSize") != CELL or m.get("inflate_m") != INFLATE:
        problems.append(f"cellSize/inflate 不是 {CELL}/{INFLATE}")
    if "blocked" in m:
        bset = {(x, y) for y, row in enumerate(m["blocked"]) for x, v in enumerate(row) if v}
        if bset != blocked or len(m["blocked"]) != H: problems.append("blocked 与 obstacles 不一致")
    P = [(s["x"], s["y"]) for s in st if s["type"] == "parking"]
    gaps = [abs(a[0]-b[0]) + abs(a[1]-b[1]) for i, a in enumerate(P) for b in P[i+1:]]
    if gaps and min(gaps) < PARKING_MIN_GAP: problems.append(f"停靠位间距只有 {min(gaps)} 格")
    keypts = [(s["x"], s["y"]) for s in st if s["type"] in ("liftDoor", "handover")]
    near_key = [p for p in P for k in keypts if abs(p[0]-k[0]) + abs(p[1]-k[1]) < 3]
    if near_key: problems.append(f"停靠位贴着升降机口/接驳点: {near_key}")
    if gaps: notes.append(f"停靠位最小间距 {min(gaps)} 格")
    # 主通道：工位最多的两行之间，逐列数可走格，取最小
    wsc = [(s["x"], s["y"]) for s in st if s["type"] == "workstation" and "note" not in s and "name" not in s]
    rows = collections.Counter(y for _, y in wsc).most_common(2)
    if len(rows) == 2 and rows[1][1] > 5:
        y0, y1 = sorted([rows[0][0], rows[1][0]])
        xs = [x for x, y in wsc if y in (y0, y1)]
        free = [sum(1 for y in range(y0 + 1, y1) if (x, y) not in blocked) for x in range(min(xs), max(xs) + 1)]
        notes.append(f"主通道净宽 {min(free)}–{max(free)} 格")
        if min(free) < AISLE_MIN * 2:  # 柱位处两侧各一条车道，每条至少 AISLE_MIN 格
            msg = f"主通道柱位处只剩 {min(free)} 格"
            if n in AISLE_ACCEPTED:
                # 已确认保留的窄处必须全部登记为互斥窄通道
                xs_all = range(min(xs), max(xs) + 1)
                narrow = {x for x, f in zip(xs_all, free) if 0 < f < AISLE_MIN * 2}
                covered = {x for p in m.get("narrowPassages", []) if p.get("policy") == "mutex" for x in range(p["x0"], p["x1"] + 1)}
                if narrow - covered: problems.append(f"窄处未登记为互斥窄通道: x={sorted(narrow - covered)}")
                else: notes.append(msg + f"，已登记 {len(m['narrowPassages'])} 段互斥窄通道")
            else:
                problems.append(msg)
    # 互斥窄通道：范围在图内，站点不越界；支路段内不能全是障碍
    for p_ in m.get("narrowPassages", []):
        if not (0 <= p_["x0"] <= p_["x1"] < W and 0 <= p_["y0"] <= p_["y1"] < H) or p_.get("policy") != "mutex":
            problems.append(f"窄通道 {p_.get('id')} 越界或 policy 不是 mutex")
    if n in BRANCH_MUTEX_MAPS and len(m.get("narrowPassages", [])) != BRANCH_MUTEX_MAPS[n]:
        problems.append(f"东端应登记 {BRANCH_MUTEX_MAPS[n]} 条互斥支路，实际 {len(m.get('narrowPassages', []))} 条")
    elif n in BRANCH_MUTEX_MAPS:
        notes.append(f"东端 {BRANCH_MUTEX_MAPS[n]} 条支路已登记互斥窄通道")
    # 接驳点与天轨提升机图块位置
    bases = [r["xy_m"] for r in m.get("references", []) if r.get("kind") == "提升机图块基点"]
    for h in (s for s in st if s["type"] == "handover"):
        if not bases: problems.append("接驳点没有对应的提升机图块"); break
        bx, by = bases[0]
        exp = (int((bx + RAIL_BLOCK_DX) / CELL), int(by / CELL))
        if (h["x"], h["y"]) != exp: problems.append(f"接驳点 {h['id']} 不在天轨站图块中心 {exp}")
    summary = {k: cnt[k] for k in ("workstation", "handover", "liftDoor", "parking")}
    print(f"{n}: {summary} {'OK' if not problems else '；'.join(problems)}" + (f"  （{'，'.join(notes)}）" if notes else ""))
    return not problems, (W, H), (lift["x"], lift["y"]) if lift else None


if __name__ == "__main__":
    here = pathlib.Path(__file__).resolve().parent.parent
    root = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else (here / "data" / "maps" if (here / "data" / "maps").exists() else here)
    res = {n: check(root / f"{n}.json", n) for n in NAMES}
    ok = all(r[0] for r in res.values())
    for ws in ("HZ1", "HZ2", "HZ3", "HZ4", "HZ5"):
        a, b = res[f"{ws}-1F"], res[f"{ws}-2F"]
        if a[1] != b[1]: ok = False; print(f"{ws}: 一二楼尺寸不同 {a[1]} / {b[1]}")
        if a[2] != b[2]: ok = False; print(f"{ws}: 一二楼升降机口不同 {a[2]} / {b[2]}")
    print("全部通过" if ok else "有未通过项")
    sys.exit(0 if ok else 1)
