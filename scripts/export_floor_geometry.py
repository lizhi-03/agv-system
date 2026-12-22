"""从脱敏 layout.dxf 裁出一层楼的原始几何（全部图层、展开嵌套图块），供 hybrid_aisles.py 做障碍校验。

在有 layout.dxf 的电脑上运行（不改 DXF，只读）：

    python -m pip install ezdxf shapely pyyaml
    python scripts/export_floor_geometry.py --dxf layout.dxf --config python-tools/dwg2grid/configs/HZ1-2F.yaml --out HZ1-2F-raw-geometry.json

输出是 JSON：坐标已换成该楼层局部坐标（米，西南内墙角为原点，与地图 JSON 一致），
每个实体带图层名、类型、所属图块路径。只保留与楼层范围（外扩 margin 米）相交的实体。
与 dwg2grid 的区别：这里不按图层筛选，也展开嵌套图块（dwg2grid 只取模型空间的 LINE/LWPOLYLINE，嵌套图块不展开），
所以墙体、柱子、门窗、小房间不论画在哪个图层、是否在图块里，都会出来，校验时再按图层判断。
"""
import argparse
import json
import math
from pathlib import Path

import yaml


def flatten(e, local, path, out, depth=0):
    """把一个实体变成若干折线，追加到 out。INSERT 递归展开。"""
    t = e.dxftype()
    layer = e.dxf.get("layer", "0")
    if t == "INSERT":
        if depth > 8:
            return
        name = e.dxf.name
        try:
            subs = list(e.virtual_entities())
        except Exception as exc:  # 个别图块（如带非等比缩放的圆弧）无法展开时记下来
            out.append(dict(layer=layer, type="INSERT_FAILED", block="/".join(path + [name]), error=str(exc),
                            pts=[local(*e.dxf.insert.xy)]))
            return
        for s in subs:
            flatten(s, local, path + [name], out, depth + 1)
        return
    pts, closed = None, False
    try:
        if t == "LINE":
            pts = [e.dxf.start.xy, e.dxf.end.xy]
        elif t in ("LWPOLYLINE", "POLYLINE", "ARC", "CIRCLE", "ELLIPSE", "SPLINE"):
            from ezdxf import path as dpath
            pts = [(q.x, q.y) for q in dpath.make_path(e).flattening(10)]  # 图纸单位 mm，弦高 10 mm
            closed = t == "CIRCLE" or (t == "LWPOLYLINE" and bool(e.closed)) or (t == "POLYLINE" and bool(e.is_closed))
        elif t in ("SOLID", "TRACE", "3DFACE"):
            vs = [e.dxf.get(k) for k in ("vtx0", "vtx1", "vtx3", "vtx2")]
            pts = [v.xy for v in vs if v is not None]
            closed = True
    except Exception:
        pts = None
    if not pts or len(pts) < 2:
        return
    out.append(dict(layer=layer, type=t, block="/".join(path), closed=closed,
                    pts=[local(q[0], q[1]) for q in pts]))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--dxf", type=Path, required=True)
    p.add_argument("--config", type=Path, required=True, help="dwg2grid 的楼层配置，如 configs/HZ1-2F.yaml（取 origin_mm、extent_m）")
    p.add_argument("--margin", type=float, default=1.0, help="楼层范围外扩（米）")
    p.add_argument("--out", type=Path, required=True)
    a = p.parse_args()
    import ezdxf
    cfg = yaml.safe_load(a.config.read_text(encoding="utf8"))
    doc = ezdxf.readfile(a.dxf)
    if doc.units != 4:
        raise SystemExit("需要以毫米为单位的 DXF")
    x0, y0 = cfg["origin_mm"]
    w, h = cfg["extent_m"]
    m = a.margin

    def local(x, y, *_):
        return [round((x - x0) / 1000, 5), round((y - y0) / 1000, 5)]

    raw = []
    for e in doc.modelspace():
        flatten(e, local, [], raw)
    keep = []
    for r in raw:
        xs = [q[0] for q in r["pts"]]; ys = [q[1] for q in r["pts"]]
        if max(xs) < -m or min(xs) > w + m or max(ys) < -m or min(ys) > h + m:
            continue
        keep.append(r)
    layers = {}
    for r in keep:
        layers[r["layer"]] = layers.get(r["layer"], 0) + 1
    data = dict(schema="floor-raw-geometry/1", map=cfg["map"], source=a.dxf.name, origin_mm=cfg["origin_mm"],
                extent_m=cfg["extent_m"], margin_m=m, units="m", layer_counts=layers, entities=keep)
    a.out.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf8")
    print(f"{len(keep)} 个实体，{len(layers)} 个图层 -> {a.out}")
    for k, v in sorted(layers.items(), key=lambda kv: -kv[1]):
        print(f"  {k}: {v}")


if __name__ == "__main__":
    main()
