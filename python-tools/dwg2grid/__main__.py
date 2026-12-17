"""从脱敏 DXF 或随包的局部几何生成楼层栅格草图（默认 HZ3 一楼，其他楼层用 configs/ 下的配置）。"""
import argparse
import json
import math
from pathlib import Path
import numpy as np
import shapely as sh
import yaml

BASE = Path(__file__).parent

def specs(value):
    """machine / lift / extra 可以写成单个 {layer,width_mm,height_mm} 或列表，也可以省略。"""
    if not value:
        return []
    return value if isinstance(value, list) else [value]

def machine_count(cfg):
    if "machine_count" in cfg:
        return cfg["machine_count"]
    return specs(cfg.get("machine"))[0]["count"]

def extract(path, cfg):
    import ezdxf
    doc = ezdxf.readfile(path)
    if doc.units != 4:
        raise ValueError("需要以毫米为单位的 DXF")
    x0,y0 = cfg["origin_mm"]
    window = sh.box(0,0,*cfg["extent_m"])
    result = []
    def local(x,y,*_):
        return (round((x-x0)/1000,5),round((y-y0)/1000,5))
    for e in doc.modelspace().query("LINE LWPOLYLINE INSERT"):
        layer = e.dxf.layer
        if e.dxftype()=="INSERT":
            pt=local(*e.dxf.insert.xy)
            if e.dxf.name==cfg["rail_lift_block"] and window.contains(sh.Point(pt)):
                result.append(["rail_lift",pt])
            continue
        if e.dxftype()=="LINE":
            pts=[local(*p.xy) for p in (e.dxf.start,e.dxf.end)]
        else:
            pts=[local(x,y) for x,y in e.get_points("xy")]
        if len(pts)<2: continue
        line=sh.LineString(pts)
        if not line.intersects(window): continue
        a,b,c,d=line.bounds
        def matches(spec_list):
            return any(layer==spec["layer"] and abs((c-a)*1000-spec["width_mm"])<5 and abs((d-b)*1000-spec["height_mm"])<5 for spec in specs(spec_list))
        if e.dxftype()=="LWPOLYLINE" and matches(cfg.get("machine")):
            result.append(["machine",[a,b,c,d]])
        elif e.dxftype()=="LWPOLYLINE" and matches(cfg.get("lift")):
            result.append(["lift",[a,b,c,d]])
        elif e.dxftype()=="LWPOLYLINE" and matches(cfg.get("extra")):
            result.append(["equipment",[a,b,c,d]])
        elif layer in cfg["columns"] and c>a and d>b:
            result.append(["column",[a,b,c,d]])
        elif layer==cfg["equipment"] and e.dxftype()=="LWPOLYLINE":
            result.append(["equipment",[a,b,c,d]])
        elif layer in cfg["walls"]+cfg["windows"]+cfg["stairs"]+cfg["columns"]:
            if e.dxftype()=="LWPOLYLINE" and e.closed:pts.append(pts[0])
            result.append(["line",pts])
    return result

def save(path,data):
    path.write_text(json.dumps(data,ensure_ascii=False,separators=(",",":"))+"\n",encoding="utf8")

def generate(features,cfg,cell,radius,out):
    w,h=cfg["extent_m"]
    if not (cell>0 and radius>=0 and all(math.isclose(v/cell,round(v/cell)) for v in (w,h))):
        raise ValueError("格长须整除边长，膨胀距离须非负")
    nx,ny=round(w/cell),round(h/cell)
    shapes=[sh.box(0,0,w,h).boundary]
    machines=[]; refs=list(cfg["references"])
    for kind,v in features:
        if kind=="rail_lift":
            refs.append(dict(kind="提升机图块基点",xy_m=v))
            continue
        geom=sh.LineString(v) if kind=="line" else sh.box(*v)
        shapes.append(geom)
        if kind=="machine":machines.append(v)
        if kind=="lift":refs.append(dict(kind="升降机候选外框",bounds_m=v))
    if len(machines)!=machine_count(cfg):
        raise ValueError(f"机台数量异常 {len(machines)}，请检查图层和范围")
    machines.sort(key=lambda v:(-round(v[1],1),v[0]))
    machines=[dict(id=f"W{i}",bounds_m=v,center_m=[round((v[0]+v[2])/2,5),round((v[1]+v[3])/2,5)]) for i,v in enumerate(machines,1)]
    union=sh.union_all(shapes)
    if radius:union=union.buffer(radius)
    sh.prepare(union)
    mask=sh.intersects_xy(union,(np.arange(nx)+0.5)*cell,(np.arange(ny)[:,None]+0.5)*cell)
    stations=cfg.get("stations",[])
    for station in stations:
        x,y=station["x"],station["y"]
        if not (0<=x<nx and 0<=y<ny) or mask[y,x]:raise ValueError(station)
    obstacles=[dict(x=int(x),y=int(y)) for y,x in zip(*np.where(mask))]
    data=dict(mapName=cfg["map"],width=nx,height=ny,cellSize=cell,description=cfg.get("description","仿真草图，单位米。W 编号临时，工位未核实。"),obstacles=obstacles,stations=stations,
              blocked=mask.astype(int).tolist(),origin="SW",inflate_m=radius,machines=machines,references=refs)
    out.parent.mkdir(parents=True,exist_ok=True)
    save(out,data)
    from PIL import Image,ImageDraw
    img=Image.fromarray(np.where(mask[::-1],70,250).astype("uint8")).convert("RGB").resize((nx*8,ny*8),Image.Resampling.NEAREST)
    draw=ImageDraw.Draw(img)
    for machine in machines:
        x,y=machine["center_m"]
        draw.text((x/cell*8,(ny-y/cell)*8),machine["id"],anchor="mm",fill="white")
    img.save(out.with_suffix(".png"))
    print(nx,ny,len(machines),len(obstacles),refs)

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--dxf",type=Path)
    p.add_argument("--floor",default="1F")
    p.add_argument("--layers-config",type=Path,default=BASE/"layers.yaml")
    p.add_argument("--cell",type=float)
    p.add_argument("--inflate",type=float)
    p.add_argument("--out",type=Path,default=Path("HZ3-1F.json"))
    p.add_argument("--export-geometry",type=Path)
    args=p.parse_args()
    cfg=yaml.safe_load(args.layers_config.read_text(encoding="utf8"))
    if args.floor!=cfg["floor"]:p.error("楼层与配置不符")
    features=extract(args.dxf,cfg) if args.dxf else json.loads((BASE/"geometry.json").read_text(encoding="utf8"))
    if args.export_geometry:save(args.export_geometry,features)
    generate(features,cfg,cfg["cell_m"] if args.cell is None else args.cell,cfg["inflate_m"] if args.inflate is None else args.inflate,args.out)

if __name__=="__main__":main()


