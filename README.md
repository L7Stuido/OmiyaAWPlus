# OmiyaAWPlus

本页源码对应 SS43 0.3.41-link.22-tps1。车辆字段、示例和跨模组调用可在[旺宫车辆接口索引](https://github.com/L7Stuido/OmiyaVehicle)查阅。自有代码采用 [GPL-3.0-only](LICENSE)，[许可范围与第三方声明](LICENSING.md)。

在 Blockbench 里做好车壳和门动画，就可以把整辆车导入 Minecraft，在站台上点门开关，或从驾驶室接线控制。项目基于 Armourer's Workshop，面向 Minecraft 1.21.1、NeoForge 和 SS43 的 Sable 物理车。整合版 JAR 包含时装工坊、OmiyaDoors 和 Omiya Train Lighting。

**历史发行包 0.3.37** SS43 客户端更新包包含整合 JAR、Revelation 列车光影和配置。服主可以单独下载整合 JAR。[下载与安装说明](https://github.com/L7Stuido/OmiyaAWPlus/releases/tag/v0.3.37)

## 安装与导入

1. 退出游戏，备份实例中旧的时装工坊整合 JAR，将发行页下载的 JAR 放入该实例的 `mods`，同一模组仅启用一份。多人游戏的客户端和服务端使用相同版本。Sable、Create、DriveBySable、DashPanels、Iris 等联动由实例另行提供。
2. 把 `.bbmodel` 放进实例的 `armourers_workshop/model-imports/`。例如制作一扇平移门，可以把分组和动画都命名为「左前门」，在该分组上设置关门起点和开门终点两个位置关键帧。
3. 在高级时装建造台选择「方块 → 内置 → 跟随」导入模型。打开「车门」，用「定位此门 / 预览动作」试开、试关，再保存并放置。模型支持主世界静态摆放和 Sable 车体。
4. 在分组或单个部件名中加入「实体」，例如「实体_踏板」，即可生成玩家碰撞。标记分组时子部件会继承标记。标记区域可以与普通方块同格，模型主方块占用自身一格。已有模型从原 BB 文件重新导入后生效。
5. 给坐垫体素块起名「座位_01」或「实体_座位」。每个名称含「座位」的体素块在顶面中心生成一个座位。空手右键坐下，按潜行键离座。需要碰撞时可同时加「实体」标记。

## NPC 入座

管理员瞄准空座后执行 `/awseat sit <目标实体>`。例如让最近的村民入座，再让它离座，可以分别执行下面两条指令。

```mcfunction
/awseat sit @e[type=minecraft:villager,sort=nearest,limit=1]
/awseat stand @e[type=minecraft:villager,sort=nearest,limit=1]
```

也可以执行 `/awseat sit <目标实体> <X> <Y> <Z> <序号>`，使用模型主方块坐标和从 1 开始的座位编号。Sable 上使用车体存储坐标。NPC 模组可在服务端主线程调用 `positions`、`sit` 和 `stand`。[VehicleSeats 接口](train-lighting/src/main/java/jp/omiyalab/trainlighting/vehicle/VehicleSeats.java)

## 车门与照明

- **车门与线控。** 同组门可由任一门的端点控制，支持手动开关、反转输入、每车左右侧关妥输出和可选防夹。可导入自定义音效并批量应用。服务端同步门状态，客户端绘制开关过程。
- **整车保存。** 模型和车门配置支持 AW 资源库、Sable Photomancy 蓝图及车包。大型模型传输带进度显示。
- **列车照明。** 项目提供车灯、仪表背光、DashPanels 灯具、车辆遮挡和玻璃的着色器补丁。启用相关视觉效果需要 Iris 和兼容的光影包。客户端包的 Rev 预设启用主世界光照和物理体独立光照，采用中性白方块光和车站固定灯光场缓存。只解压外层更新包，保留 shaderpacks 中的光影 ZIP 和同名设置文件。

在车门预览中打开「高亮预览」，黄色斜纹会随有「实体」标记的门板一起移动。图中是同一扇测试门的两个位置。

| 闭门 | 开门 |
| --- | --- |
| ![闭门时的实体门板](investigation/整车带门回归/SS43-0.3.30-实体高亮-闭门.png) | ![开门后的实体门板](investigation/整车带门回归/SS43-0.3.30-实体高亮-开门.png) |

## 构建与验证

使用 JDK 21、Gradle 8.14.3 和 Python 3.11 或更新版本。将 JDK 设为 `JAVA_HOME`，确保 `python` 可从命令行运行。构建会从现有 SS43 实例的 `mods` 读取联动依赖，包括时装工坊、Sable、Create、Copycats、DriveBySable、DashPanels 及附属、Iris 和 Sable Photomancy。将下面的路径换成本机实例目录，在仓库根目录执行。

```powershell
gradle -p train-lighting "-PinstanceMods=C:/Minecraft/.minecraft/versions/1.21.1SS43/mods" :doors:unitTest assembleWorkshop
```

安装件输出在 `train-lighting/build/distribution/`。仓库保留了构建所用的 astrabeta11 基包。制作光影补丁时，将兼容的输入 ZIP 和输出目录传给 `python train-lighting/build_shaderpack.py`。

| 目录 | 内容 |
| --- | --- |
| `grok-version/` | 时装工坊源码、Blockbench 导入器、高级建造台、资源库与模型传输 |
| `train-lighting/` | 列车照明、模型碰撞、联动接口、光影补丁与整合打包脚本 |
| `train-lighting/doors/` | OmiyaDoors 门状态、音效与测试 |
| `investigation/整车带门回归/` | 发行检查、模型导入与蓝图回归工具、SS43 实机截图 |
| `OmiyaAW++/` | 早期独立模型导入原型 |

0.3.37 通过了 72 项 Doors 测试。隔离 SS43 实测了静态座位、Sable 车辆移动跟随、村民入座、占座互斥，以及含车门、实体和座位的模型导出与重读。两个下载文件的 SHA-256 见发行页。

## 来源与授权

时装工坊上游由 Armourer's Workshop 项目维护，本仓库提供 SS43 的修改与整合。随附的上游源码保留 CC BY-NC-SA 3.0 许可；各附属模块的授权见其模组元数据。[上游项目](https://github.com/Armourers-Workshop/Armourers-Workshop) · [上游许可证全文](grok-version/LICENSE)
