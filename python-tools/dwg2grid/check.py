"""检查地图，一并支持按现有前端的整数格宽导出保存请求，不联网。"""
import argparse,json
from pathlib import Path
p=argparse.ArgumentParser()
p.add_argument("file",type=Path)
p.add_argument("--display-cell",type=int)
p.add_argument("--api-out",type=Path)
args=p.parse_args()
d=json.loads(args.file.read_text(encoding="utf8"))
w,h=d["width"],d["height"]
assert len(d["blocked"])==h and all(len(row)==w for row in d["blocked"])
block={(x,y) for y,row in enumerate(d["blocked"]) for x,b in enumerate(row) if b}
assert block=={(v["x"],v["y"]) for v in d["obstacles"]}
assert len(block)==len(d["obstacles"])
n=len(d["machines"])
assert len({m["id"] for m in d["machines"]})==n
if d["mapName"]=="HZ3-1F": assert n==63
for m in d["machines"]:
    x,y=m["center_m"]
    assert (int(x/d["cellSize"]),int(y/d["cellSize"])) in block
for s in d["stations"]:
    x,y=s["x"],s["y"]
    assert 0<=x<w and 0<=y<h and (x,y) not in block
print("OK",w,h,len(block),len(d["machines"]))
if args.api_out:
    if not args.display_cell or args.display_cell<1:p.error("请提供前端采用的正整数格宽")
    if args.file.resolve()==args.api_out.resolve():p.error("禁止覆盖输入")
    body={k:d[k] for k in ("mapName","width","height","description","obstacles","stations")}
    body["cellSize"]=args.display_cell
    body["description"]+=f' 物理格长 {d["cellSize"]} m，西南角为原点，y向北。'
    args.api_out.write_text(json.dumps(body,ensure_ascii=False),encoding="utf8")
