# Immersive Portals Classic（沉浸式传送门经典版）

[English](README.md) · [简体中文](README_zh_CN.md)

面向 **Minecraft 1.7.10** 与 **GT New Horizons 2.9.2** 的沉浸式传送门模组：透过传送门实时观察另一端世界，支持隔门交互、跨维度自动化与无缝穿越。

## 安装说明

请在客户端和服务端同时安装本模组。

- **Minecraft**：`1.7.10`
- **Forge**：`10.13.4.1614`
- **前置依赖**：`GTNHLib 0.11.58+`、`UniMixins`
- **可选联动**：Angelica（光影管线、动态纹理、门内阴影）、Roxy & Voxy（远景地形复用）、JourneyMap、Hodgepodge、Waila、ServerUtilities、GregTech 5、StructureLib、ModularUI 2、应用能源 2（AE2）、Ender IO、Et Futurum Requiem

## 核心特性

### 黑曜石下界传送门

在主世界或下界点燃任意封闭的黑曜石框架即可生成双向无缝传送门。框架可以是异形、竖直或水平，最大支持 **21 × 21 格**；破坏框架会断开连接。

### 自定义传送门与编辑工具

命令与编辑工具默认需要 2 级管理员权限。在服务端启用 `creativeEditing` 后，非管理员的创造模式玩家也可创建并管理自己的传送门组。绑定实体框架的门组仅支持查看与删除，自定义传送门可自由移动、缩放、变型与旋转。

#### 传送门调谐器（`/ipr tuner`）
整合了自定义传送门建门、编辑与无框门调谐功能；手持时自动显示紧凑的暗色半透明 HUD，可通过控制设置中的默认无绑定快捷键（`控制 → 沉浸式传送门经典版 → 切换调谐器 HUD 光标`）切出光标直接点击交互或拖动 HUD，再次按下快捷键即可恢复正常移动。
- **快速建门与编辑**：右击方块或空气标记入口，前往目标位置（支持跨维度）再次右击放置出口（放置第二个门面时无视方块阻挡）。右击已有传送门可直接调谐或打开编辑面板，潜行右击可打开完整编辑 GUI。
- **精细模式**：潜行左击切换模式（**快速**、**三点**、**拖动**、**复制**）；潜行滚轮切换自由定位或细至 **1/64 格**的网格吸附。放置中左击回退上一步；空闲时在任意模式下左击传送门即可打开编辑面板；中键拾取目标门尺寸，潜行中键撤回。
  - **三点**：依次点选两端左下角、右下角和左上角，出口宽度决定缩放倍数。
  - **拖动**：拖动中心点沿平面平移，或拖动边/角点联动调整尺寸，支持锁宽、锁高、等比例及固定对边/中心锚点。
  - **复制**：创建共享原目的地的单向副本。
- **门形与边缘**：内置 `rectangle`（矩形）、`ellipse`（椭圆）、`arch`（拱形）、`diamond`（菱形）、`octagon`（八角形）、`ring`（圆环，如 `ring=45`）、`arc`（弧面，如 `arc=120` 或 `arc=-120`）、`cylinder`（圆柱）及最多 32 顶点的自定义多边形绘制；支持 `auto`、`off`、`outline`、`ember` 边缘外观。
- **撤销**：`/ipr undo` 可撤回最近一次自定义传送门操作（含删除），每次服务器运行期间每位玩家最多保留 12 步历史。

#### 传送门命令棒（`/ipr stick`）
潜行右击循环切换预设，普通右击执行：查看门面信息，切换穿越 / 跨门交互 / 双向 / 双面开关，执行方块通行检查，或查看统计与可编辑门组列表。

#### 传送门锚具与发射器（`/ipr anchor`、`/ipr launcher`）
- **传送门锚具**：支持在地面、墙面、天花板或空中放置跨维度或同维度开口，提供实时净空/遮挡预览与配置面板。
- **传送门发射器**：依次右击两次（支持穿透已有传送门瞄准对面）在墙面、地面、天花板或空中连接两处开口，提供实时放置预览、动态涡旋展开与发光边缘。滚轮调高、潜行滚轮调宽、潜行右击清除。

### 隔门交互

- **方块与实体**：隔门挖掘方块（保留手持工具采掘等级与耐久规则，兼容匠魂工具）、攻击生物、放置方块、装水、挤奶、饮用或投掷药水，中键选取对应方块或物品。
- **机器工具与 Waila**：支持隔门使用格雷科技手动扳手、螺丝刀、软锤与硬锤。Waila 可隔门显示目标名称、维度、生物血量、机器进度以及受支持机器的储能量（GT 与 AE2 储能需验证归属）。
- **跨维度界面**：支持跨维度打开箱子、陷阱箱、末影箱、漏斗、发射器、投掷器、熔炉、工作台、铁砧及 Et Futurum Requiem 方块。退出潜行后**空手右击**可打开受支持的模组机器界面（已于 **GTNH 2.9.2** 实测）：

| 模组 | 已验证的远端界面与说明 |
| --- | --- |
| GregTech | LV 研磨机、压缩机、电炉、合金炉、卷板机、提取机、车床、线材轧机、离心机（启用 ModularUI 2、无覆盖板且未开启私人访问的标准配方机器）。 |
| Ender IO | SAG 磨粉机与合金炉，含红石控制、侧面 IO 配置与熔炼模式。 |
| 应用能源 2 | 压印器、高级压印器、谐振仓、水晶生长仓、陨石箱子、物质聚合器、分子装配室、ME 量子链接仓与空间 IO 端口。ME 终端与线缆部件需本地区块已加载。 |

服务端会沿整条路径校验触及距离、视线遮挡、区块加载、Forge 事件、PvP 规则与领地权限。可通过 `useThroughPortals` 全局开关，或在编辑器中按门单独关闭交互。

### 跨维度自动化与多方块结构

- **方块通行、红石、漏斗与爆炸**：支持活塞隔门推拉方块（可用 `/ipr probe` 检查对齐与几何通行条件）、跨门传递红石信号（`redstoneThroughPortals`）、漏斗隔门交互容器（`hopperThroughPortals`）以及跨门爆炸冲击（`explosionsThroughPortals`）。
- **跨维度多方块**：需使用比例为 `1`、与方块网格对齐的公开双向平面门，截面完整落入开口，两侧区块均已加载，且传送门、控制器、仓口与领地归属一致。
  - **格雷科技 5（`5.09.54.277`）与 StructureLib（`1.4.47`）**：支持真空冷冻机、聚爆压缩机及 GT++ 大规模自动装配机等 3 × 3 × 3 空心结构（含 90° 出口转向），并包含大型化学反应釜、工业高炉、工业熔炉、旧版热解炉、大型热交换机、大型半流质发电机与两级固体氧化物燃料电池适配。关闭传送门前请先停机。
  - **应用能源 2（`rv3-beta-1104-GTNH`）**：开启 `connectMeNetworks` 后，将两侧 ME 控制器隔门正对放置（跨门连续尺寸仍须满足 7 × 7 × 7 限制）。合成 CPU、空间塔与量子环应各自完整保留在同一维度。

### 穿越、渲染与性能调优

- **实体穿越**：开启 `entityTravel` 后，骑乘坐骑/船/矿车、拴绳动物、弹射物、下落方块与点燃的 TNT 均可无缝穿门。
- **重力旋转**：对旋转门开启 `gravity`（且服务端允许 `rotateGravity`）后，重力方向与视角倾斜会在 **8 个游戏刻**内平滑过渡恢复。
- **配置项**：在**模组 → Immersive Portals Classic → 配置**中调节：
  - 客户端渲染：可调低 `portalResolution`、`maxViews`、`maxDepth`、`renderBudgetMs` 并保持 `adaptiveResolution` 开启；`editorHud`、`editorPreview`、`portalParticles` 可独立开关。
  - 服务端开销：可调整 `remoteRadius`、`maxChunks`、`loadsPerTick` 与 `sectionsPerTick`。
  - 光影与远景联动：支持 `shaderPortals`、`dimensionShaders`、`portalShadows`、`maxShaderViews`、`shaderMemoryMiB`、`prepareDimensions`、`reuseTerrainStorage`、`reuseTerrainAtlas`；单人模式可通过 `smoothArrivalGeneration` 搭配 Hodgepodge 平滑分摊跨维后的初次地形生成。

## 命令速查（`/ipr`）

`<...>` 必填 · `[...]` 可选 · `|` 任选其一

```text
/ipr help [子命令]
/ipr tuner
/ipr stick
/ipr anchor
/ipr launcher
/ipr undo
/ipr make <宽> <高> <维度> <X> <Y> <Z> [双向] [双面]
/ipr move [origin|exit] <X> <Y> <Z> [门组 ID]
/ipr modify size <宽> <高> [门组 ID]
/ipr modify scale <倍数> [门组 ID]
/ipr modify rotation <x|y|z> <角度> [门组 ID]
/ipr modify facing <north|south|east|west|up|down> [门组 ID]
/ipr modify destination <维度> <X> <Y> <Z> [门组 ID]
/ipr modify shape <rectangle|ellipse|arch|diamond|octagon|ring|arc|cylinder> [门组 ID]
/ipr modify edge <auto|off|outline|ember> [门组 ID]
/ipr modify <开关项> <true|false> [门组 ID]
/ipr probe [方向 x y z]
/ipr info [门组 ID]
/ipr list [页码]
/ipr stats
/ipr remove [门组 ID]
```

| 子命令 / 参数 | 说明 |
| --- | --- |
| `make` / `create` | 在前方两格生成入口；坐标为出口底边中点（`~` 相对玩家），默认双向且双面。 |
| `move` / `destination` | 按门面中心定位（`~` 相对当前端点）；`move` 指定 ID 时默认移动入口。 |
| `size` / `scale` | 入口最小 `0.25 × 0.25`，缩放范围 `0.0625` 至 `16`，缩放后两端均不得超过 `64 × 64`。 |
| `shape` | 支持 `ring=45`（内孔百分比）与 `arc=120` / `arc=-120`（弯曲角度，宽度为弧长）。 |
| `开关项` | `twoway`、`twosided`、`visible`、`teleportable`、`interactable`、`private`、`gravity`。 |
| `门组 ID` | 来自 `/ipr list` 且至少 4 位的唯一前缀；省略时优先选中准星对准的门，其次取 16 格内最近的门。 |
| `remove` / `delete` | 立即删除整个传送门组。 |

### 示例

创建通往主世界的 `2 × 3` 传送门，将出口升高一格，并将视野绕 Y 轴旋转 90°（修改时请瞄准入口）：

```text
/ipr make 2 3 0 120 70 -40
/ipr move exit ~ ~1 ~
/ipr modify rotation y 90
```

## 许可证与致谢

本项目采用 [Apache License 2.0](LICENSE.txt) 开源许可。

本项目改编自 nightsult 以 Apache License 2.0 发布的 [Immersive Portals Reforged](https://github.com/nightsult/Immersive-Portals-Reforged)，灵感源自 qouteall 以 Apache License 2.0 发布的 [Immersive Portals](https://github.com/iPortalTeam/ImmersivePortalsMod)。完整署名信息请见 [NOTICE](src/main/resources/META-INF/NOTICE)。
