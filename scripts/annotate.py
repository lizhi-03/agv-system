"""给 dwg2grid 生成的 10 张楼层地图标注工位/接驳点/升降机口/停靠位（规则和例外见 docs/devlog.md）。

用法：python scripts/annotate.py <输入目录> <输出目录>，例如 python scripts/annotate.py data/maps data/maps
只用 JSON 里的 blocked、machines、references 重新计算 stations 和 description，可重复运行。
"""
import json, sys, math

OFFSET = 1  # 工位相对紧贴格向外偏移的格数
from collections import deque
def bfs(B, start):
    H, W = len(B), len(B[0]); seen = {start}; q = deque([start])
    while q:
        x, y = q.popleft()
        for nx, ny in ((x+1,y),(x-1,y),(x,y+1),(x,y-1)):
            if 0 <= nx < W and 0 <= ny < H and not B[ny][nx] and (nx,ny) not in seen:
                seen.add((nx,ny)); q.append((nx,ny))
    return seen
report = []

# 用户 12-17 确认：HZ5 两层主通道柱位处只剩 2 格（1 m），保留真实结构，仿真中设为窄通道、互斥通行（同一时刻只允许一台 AGV 占用，禁止会车）
NARROW_MUTEX = {'HZ5-1F', 'HZ5-2F'}
NARROW_MIN = 4
# 复查意见（12-17）：HZ1-2F、HZ4-2F 东端小房间把主通道分成两条 3 格宽支路，工位在支路正中行，也登记为互斥窄通道
# (x0, x1, y0, y1, 名称)，从小房间墙体西端起到东墙
BRANCH_MUTEX = {
    'HZ1-2F': [(243, 254, 42, 44, '东端南支路'), (245, 254, 47, 49, '东端北支路')],
    'HZ4-2F': [(227, 238, 42, 44, '东端南支路'), (229, 238, 47, 49, '东端北支路')],
}  # 两侧工位行之间可走格少于 4（即柱位处每侧不足 2 格）视为窄通道


def narrow_passages(B, st):
    """主通道（工位最多的两行之间）里，可走格不足 NARROW_MIN 的相邻列合并成一段。"""
    from collections import Counter
    wsc = [(s['x'], s['y']) for s in st if s['type'] == 'workstation' and 'note' not in s and 'name' not in s]
    (ya, _), (yb, _) = Counter(y for _, y in wsc).most_common(2)
    y0, y1 = sorted((ya, yb))
    xs = [x for x, y in wsc if y in (y0, y1)]
    cols = [x for x in range(min(xs), max(xs) + 1)
            if 0 < sum(1 for y in range(y0 + 1, y1) if not B[y][x]) < NARROW_MIN]
    segs = []
    for x in cols:
        if segs and x == segs[-1][1] + 1: segs[-1][1] = x
        else: segs.append([x, x])
    return [dict(id=f'N{i}', x0=a, x1=b, y0=y0 + 1, y1=y1 - 1, policy='mutex',
                 note='柱位窄通道 1 m，禁止会车，同一时刻只允许一台 AGV 占用；实际安全性需按 AGV 外形和现场净距复核')
            for i, (a, b) in enumerate(segs, 1)]

def describe(name, st, flagged, special):
    """按标注现状写 description（仿真假设，详见 devlog.md）。"""
    base = '仿真草图，单位米，格长 0.5 m，膨胀 0.4 m，西南内墙角为原点。'
    if name in ('HZ1-1F', 'HZ2-1F'):
        pts = '、'.join(s['name'] for s in st if 'name' in s)
        body = f'无包覆机；已标取送点（{pts}，放在升降机口旁，属简化假设）、升降机口、3 个停靠位。'
    else:
        n = sum(s['type'] == 'workstation' for s in st)
        body = f'已标 {n} 个工位（W 编号同机台，按作业面外偏 1 格的仿真假设）'
        body += '、接驳点' if name.endswith('2F') else ''
        body += '、升降机口、3 个停靠位。'
        if flagged: body += f'{"、".join(flagged)} 标在机台另一端，上下料方向待现场确认。'
        if special: body += f'{"、".join(x[0] for x in special)} 暂不标，待现场确认。'
    return base + body

def annotate(path, lift, handover, parking, out, seed=None, points=()):
    m = json.load(open(path, encoding='utf8')); B = m['blocked']; c = m['cellSize']
    reach = bfs(B, lift or seed)
    ys = [mm['center_m'][1] for mm in m['machines']] or [0]; mid = (max(ys)+min(ys))/2
    st, problems, flagged, special = [], [], [], []
    for mm in m['machines']:
        x0, y0, x1, y1 = mm['bounds_m']; cx = int(mm['center_m'][0]/c); cy = int(mm['center_m'][1]/c)
        if x1 - x0 > y1 - y0:  # 横放的机台：朝东头找（HZ5-1F 东侧 4 台）
            x, y, dx, dy = int(x1/c), cy, 1, 0
        else:
            north = mm['center_m'][1] > mid
            x, y, dx, dy = cx, (int(y0/c) if north else int(y1/c)), 0, (-1 if north else 1)
        # 工位必须紧贴机台端部：膨胀 inflate_m 后，端部外第一个可走格最多隔 ceil(inflate/cell)+1 格。
        # 原来是沿一个方向找 12 格，会越过墙/小房间，或者找不到就放弃。
        reach_steps = math.ceil(m.get('inflate_m', 0.4) / c) + 1
        def probe(x, y, dx, dy):
            for _ in range(reach_steps + 1):
                if (x, y) in reach:
                    # 仿真假设（12-17 用户确认）：沿作业面外法线再偏移 OFFSET 格（0.5 m），给交接留余量
                    ox, oy = x + dx * OFFSET, y + dy * OFFSET
                    if (ox, oy) in reach: return ox, oy
                    # 偏移格越界或是障碍：说明紧贴格就在单格宽的边缘通道里，标上会堵死通道，单独处理（不标，记 devlog）
                    special.append((mm['id'], (x, y), (ox, oy)))
                    return 'skip'
                x += dx; y += dy
            return None
        hit = probe(x, y, dx, dy); side = 'main'
        if hit is None:
            # 靠主通道一端被挡（如二楼西头小房间），改用另一端，标记待现场确认
            if dx: hit = probe(int(x0/c) - 1, y, -1, 0)
            else: hit = probe(cx, int(y1/c) if dy < 0 else int(y0/c), 0, -dy)
            side = 'opposite'
        if hit == 'skip':
            continue
        if hit is None:
            problems.append(mm['id']); continue
        rec = dict(id=mm['id'], x=hit[0], y=hit[1], type='workstation')
        if side == 'opposite':
            rec['note'] = '靠主通道一端被墙体挡住，暂标在另一端，上下料方向待现场确认'
            flagged.append(mm['id'])
        st.append(rec)
    for i,(name,p) in enumerate(points,1): st.append(dict(id=f'W{i}', x=p[0], y=p[1], type='workstation', name=name))
    if lift: st.append(dict(id='L1', x=lift[0], y=lift[1], type='liftDoor'))
    if handover: st.append(dict(id='H1', x=handover[0], y=handover[1], type='handover'))
    for i, p in enumerate(parking, 1): st.append(dict(id=f'P{i}', x=p[0], y=p[1], type='parking'))
    for s in st:
        assert (s['x'], s['y']) in reach, s
    assert len({(s['x'], s['y']) for s in st}) == len(st), 'dup'
    # 偏移后检查：站点当障碍（后端 A* 的规则）时，升降机口/种子能到达的区域只少了站点本身；每个站点都有可走邻格
    occupied = {(s['x'], s['y']) for s in st}
    Bs = [[1 if (B[y][x] or (x, y) in occupied) else 0 for x in range(len(B[0]))] for y in range(len(B))]
    start = lift or seed
    r2 = bfs([[1 if (B[y][x] or ((x, y) in occupied and (x, y) != start)) else 0 for x in range(len(B[0]))] for y in range(len(B))], start)
    cut = len(reach) - len(occupied) - len(r2)
    lonely = [s['id'] for s in st if not any((s['x']+a, s['y']+b) in r2 for a, b in ((1,0),(-1,0),(0,1),(0,-1)))]
    # 主通道剩余净宽：每个工位沿外法线方向到下一个障碍/站点之间的空格数，取最小
    widths = []
    for s_ in st:
        if s_['type'] != 'workstation' or 'name' in s_ or 'note' in s_: continue
        for a, b in ((0,1),(0,-1),(1,0),(-1,0)):
            nx, ny = s_['x'] + a, s_['y'] + b
            bx, by = s_['x'] - a * (OFFSET + 1), s_['y'] - b * (OFFSET + 1)
            if (nx, ny) in r2 and 0 <= bx < len(B[0]) and 0 <= by < len(B) and B[by][bx]:
                n = 0
                while (nx, ny) in r2 and (nx, ny) not in occupied: n += 1; nx += a; ny += b
                widths.append((n, s_['id'])); break
    m['stations'] = st
    if m['mapName'] in NARROW_MUTEX:
        m['narrowPassages'] = narrow_passages(B, st)
    if m['mapName'] in BRANCH_MUTEX:
        m['narrowPassages'] = [dict(id=f'N{i}', x0=a, x1=b, y0=c, y1=d, policy='mutex',
                                    note=f'{name}：工位在支路正中，两侧各剩 1 格，同一时刻只允许一台 AGV 进入；实际安全性需按 AGV 外形和现场净距复核')
                               for i, (a, b, c, d, name) in enumerate(BRANCH_MUTEX[m['mapName']], 1)]
    m['description'] = describe(m['mapName'], st, flagged, special)
    if m.get('narrowPassages'):
        m['description'] += (f"主通道柱位处 {len(m['narrowPassages'])} 段窄通道（2 格，1 m），互斥通行。" if m['mapName'] in NARROW_MUTEX
                             else f"东端 {len(m['narrowPassages'])} 条支路为互斥窄通道。")

    report.append(dict(map=m['mapName'], special=special, flagged=flagged, cut=cut, lonely=lonely, min_clear=min(widths) if widths else None))
    json.dump(m, open(out, 'w', encoding='utf8'), ensure_ascii=False, separators=(',', ':'))
    print(path, len(st), 'W', sum(s['type']=='workstation' for s in st), '改用另一端:', flagged, '走不到:', problems)
    return problems

if __name__ == '__main__':
    import sys
    src, dst = sys.argv[1], sys.argv[2]
    P1, P2 = [(17,8),(17,16),(17,24)], [(2,4),(2,10),(2,16)]
    Q1 = [(17,6),(17,12),(17,18)]
    Q5 = [(190,6),(190,12),(190,18)]  # HZ5：升降机口南侧、贴东墙
    jobs = {
      'HZ3-1F': dict(lift=(13,34), handover=None, parking=P1),
      'HZ3-2F': dict(lift=(13,34), handover=(24,17), parking=P2),
      'HZ1-1F': dict(lift=(13,26), handover=None, parking=Q1, points=[('包覆纱送达点',(19,30)),('空载具车取货点',(19,22))]),
      'HZ1-2F': dict(lift=(13,26), handover=(24,17), parking=P2),
      'HZ2-1F': dict(lift=(13,26), handover=None, parking=Q1, points=[('包覆料取货点',(19,30)),('空包覆管还回点',(19,22))]),
      'HZ2-2F': dict(lift=(13,26), handover=(24,74), parking=P2),
      'HZ4-1F': dict(lift=(13,26), handover=None, parking=Q1),
      'HZ4-2F': dict(lift=(13,26), handover=(24,74), parking=P2),
      # HZ5 升降机在东侧外墙偏南（用户 12-17 核对原图：门口中心距南墙约 12.4 m），两层取 (189,24)
      'HZ5-1F': dict(lift=(189,24), handover=None, parking=Q5),
      'HZ5-2F': dict(lift=(189,24), handover=(36,16), parking=Q5),
    }
    for n, kw in jobs.items():
        annotate(f'{src}/{n}.json', out=f'{dst}/{n}.json', **kw)
    json.dump(report, open(f'{dst}/annotate-report.json', 'w', encoding='utf8'), ensure_ascii=False, indent=1)
