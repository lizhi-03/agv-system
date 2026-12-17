# HZ3 一层栅格草图

本包由脱敏版 layout.dxf 重建，只覆盖 3 号厂房一楼，未使用现场点表。可用于论文方案讨论，实际调度需复核设备、通道、门和停靠位置。解压后在包含 dwg2grid 的父目录执行。

    python -m pip install -r dwg2grid/requirements.txt
    python -m dwg2grid --out rebuilt.json
    python -m dwg2grid.check rebuilt.json

默认读取 geometry.json 中的局部几何，单位为米，无需完整 CAD。若有对应的脱敏版布局图，可从头生成。

    python -m dwg2grid --dxf layout.dxf --floor 1F --layers-config dwg2grid/layers.yaml --cell 0.5 --inflate 0.4 --out HZ3-1F.json

## 数据约定

- 96 × 46 m，西南内墙角为原点，向东为 x，向北为 y。blocked[y][x] 从南往北，1 为封锁，0 仅表示没检出障碍。预览图上方为北。格中心坐标为 ((x+0.5)×cellSize, (y+0.5)×cellSize) 米。
- 障碍取墙窗、柱、楼梯线、部分设备、候选升降机外框和包覆机。外边界闭合，膨胀后按格心判断，窄道可能消失。嵌套图块未展开，提升机只保留基点，未计完整占地。图块、门扇活动范围和通行性需人工复核。
- 机台按 1.3 × 18.3 m 矩形轮廓提取，北排从西往东 W1–W33，南排从西往东 W34–W63，仅作仿真索引。bounds_m 为 [西,南,东,北]，center_m 在设备内，不能直接用作停车格。
- references 为图面参考。文字位置、图块基点均不等于停车位。stations 暂为空，确认后可在 layers.yaml 的 stations 填入包含 id、type、x、y 的列表并重新生成。
- cellSize 是物理格长 0.5 m。若向现有 Java /map/save 导出，先确认前端整数格宽和纵轴方向。用下列命令生成精简请求体，20 仅为显示格宽示例。导出不会写库，未联调，正式保存将产生地图版本。

    python -m dwg2grid.check HZ3-1F.json --display-cell 20 --api-out save-body.json

## 其他车间读图记录

按原图厂房编号对应 HZ 编号，尚未核对 MES。轨道站距二层南端直线起点的纵向距离由南至北分别为 HZ4 4.998 m、HZ1 38.762 m、HZ2 126.962 m、HZ3 157.734 m、HZ5 215.167 m。这些数值不是沿完整环路的累计里程。每处可见一组提升机图块和二楼一处物料接驳区标注，未指定各区停车格数。

图内 HZ3 一楼 63 台、二楼 78 台。HZ4 一楼 74 台，二楼轮廓与汇总为 103 台，另有 105 台文字需核实。HZ5 一楼标注 64 台、二楼 81 台，轮廓尺寸不一，需设备清单确认。其他楼层没有生成 W 编号。HZ1 和 HZ2 一楼的取送点数量和精确位置未确认。

按升降机文字位置，HZ1–HZ4 位于各厂房西侧，HZ5 位于东侧。升降机与天轨提升机应分别标注。停靠位需按门向、交接面、避让和转弯空间确认。

## 其他 9 张楼层（2026-12-17）

每层一个配置，放在 configs/ 下，记录该厂房内墙西南角原点、范围、机台尺寸和数量。参数和 HZ3-1F 相同：cell 0.5 m，inflate 0.4 m。原来的 layers.yaml（HZ3-1F）没有改。在 python-tools/ 下运行：

    for m in HZ1-1F HZ1-2F HZ2-1F HZ2-2F HZ3-2F HZ4-1F HZ4-2F HZ5-1F HZ5-2F; do
      python -m dwg2grid --dxf ../data/raw/layout.dxf --floor ${m#*-} \
        --layers-config dwg2grid/configs/$m.yaml --cell 0.5 --inflate 0.4 --out ../data/maps/$m.json
    done
    python ../scripts/annotate.py ../data/maps ../data/maps   # 标注四类点
    python ../scripts/check_marks.py ../data/maps             # 检查数量和连通性

layout.dxf 中，右侧平面是一楼，左侧平面是二楼。厂房从北到南依次是 HZ5、HZ3、HZ2、HZ1、HZ4。代码有几处小改动：machine、lift、extra 可以写成列表；新增 machine_count；description 可以在配置里写。
