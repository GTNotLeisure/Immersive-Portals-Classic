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

在物品栏中悬停查看工具状态，按住 **Shift** 展开操作列表。每行按「操作：热键」显示，攻击、使用、选取方块和潜行会跟随你的键位设置。

命令与编辑工具默认需要 2 级管理员权限。在服务端启用 `creativeEditing` 后，非管理员的创造模式玩家也可创建并管理自己的传送门组。绑定实体框架的门组仅支持查看与删除，自定义传送门可自由移动、缩放、变型与旋转。

#### 传送门调谐器（`/ipr tuner`）
调谐器可创建、编辑和配对传送门。在 `控制 → 沉浸式传送门经典版 → 切换调谐器 HUD 光标` 绑定快捷键后，按下该键即可点击或拖动 HUD，再按一次恢复移动。

调谐器空闲时，**潜行 + 左击**循环切换模式，也可在创造物品栏直接选取对应预设。放置中左击回退一步，空闲时对准已有传送门左击打开编辑面板。中键拾取目标门尺寸，潜行中键撤销编辑。

| 调谐器模式 | 操作方法 |
| --- | --- |
| 快速 | 右击方块或空气标记入口，再次右击放置出口。出口可跨维度放置，放置时忽略方块阻挡。右击已有门可调谐或编辑，潜行右击可打开完整编辑面板。 |
| 三点 | 依次右击左下角、右下角、左上角，再到出口重复这三步。两端可在不同维度，出口宽度决定等比缩放倍数。 |
| 拖动 | 按住右键拖动后松开，或右击两次。拖中心可沿门面平移，拖边或角可联动调整两端尺寸。抓取时按住 Alt 可从任意位置平移。面板可锁定宽、高或比例，也可固定对边或中心。 |
| 复制 | 右击可编辑的门面，再右击新位置。生成的单向副本沿用原出口。 |

潜行滚轮切换吸附方式。快速以外的模式可在工具页的 `1/` 输入框填写 3 至 64 的分母，启用精细吸附后用潜行滚轮调整分母。放置时，Ctrl + 中键切换移动、旋转或缩放，Alt + 滚轮选择控制轴，Ctrl + 滚轮调节数值，同时潜行可减小步长。

- **门形与边缘**包括 `rectangle`（矩形）、`ellipse`（椭圆）、`arch`（拱形）、`diamond`（菱形）、`octagon`（八角形）、`ring`（圆环，如 `ring=45`）、`arc`（弧面，如 `arc=120` 或 `arc=-120`）和 `cylinder`（圆柱）。边缘可选 `auto`、`off`、`outline`、`ember`。
- **钢笔**位于调谐器的「门形」页。单击画直线，拖动画三次贝塞尔曲线，单击线段插点，单击首点闭合。按住 Ctrl 拖动锚点或控制柄，Shift 将方向限制为 45° 的倍数。Alt 单击锚点转为角点，Alt 拖锚点恢复双柄，Alt 拖控制柄只调整一侧。
- **自交选区**支持多条路径，共用 32 个锚点。闭合后按 `N` 可画另一个门洞或内孔，也可从已有锚点起笔。按 `F` 切换奇偶填充（默认，重叠两次留空）和非零环绕填充（同向重叠仍可通行）。右击锚点删除，`Ctrl+Z` 撤销。启用世界预览后按 `P` 查看效果。
- **撤销**：`/ipr undo` 可撤回最近一次自定义传送门操作（含删除），每次服务器运行期间每位玩家最多保留 12 步历史。

#### 传送门命令棒（`/ipr stick`）
潜行右击循环切换预设，普通右击执行：查看门面信息，切换穿越 / 跨门交互 / 双向 / 双面开关，执行方块通行检查，或查看统计与可编辑门组列表。

#### 传送门锚具与发射器（`/ipr anchor`、`/ipr launcher`）
两件工具均可**左击打开设置**，分别保存宽度、高度和吸附方式。默认吸附到方块中心，也可选择自由、边界，或在 `1/` 后输入 3 至 64 的等分数。贴墙放置时沿墙面横向吸附，保留支撑高度。

选择**贴面**可沿墙面、地面或天花板放置。选择**悬浮**可沿视线放置，距离为 1 至 64 格，还能相对视线调整偏航角、俯仰角和翻滚角。前方有方块遮挡或发射器射程较短时，实际距离会相应缩短。

手持锚具或发射器时，操作提示统一显示在快捷栏上方。锚具不再单独显示侧栏。

- **传送门锚具**右击打开与调谐器风格一致的创建与配对界面，可选择目标维度。要关闭自己用锚具打开的一对门，瞄准任意一端**潜行右击**（默认 Shift + 右键），两端会一起收拢。要清除当前锚具的待配对端，对准空处潜行右击即可。
- **传送门发射器**依次右击两处建立连接，每一发独立决定门的朝向。可以先打墙面，再打地面或天花板，也可以反过来。支持穿过已有传送门瞄准，预览会显示每一发的落点。开门时可见涡旋动画和发光边缘。潜行右击清除当前发射器的门。

手持发射器时，普通滚轮切换快捷栏。按住左侧或右侧 **Alt** 后滚动才会调节发射器。首发后尺寸锁定，完成配对或清除后可再次调整。待配对时仍可调节射程。

| 发射器按键 | 滚轮每格的变化 |
| --- | --- |
| Alt + 滚轮 | 高度调整 1 格，范围 3 至 12 格 |
| Alt + 潜行（默认 Shift）+ 滚轮 | 宽度调整 2 格，范围 3 至 15 格，仅奇数 |
| Alt + Ctrl + 滚轮 | 射程调整 8 格，最小 8 格，最大值由服务器设置 |

### 隔门交互

- **方块与实体**：隔门挖掘方块（保留手持工具采掘等级与耐久规则，兼容匠魂工具）、攻击生物、放置方块、装水、挤奶、饮用或投掷药水，中键选取对应方块或物品。
- **机器工具与 Waila**：支持隔门使用格雷科技手动扳手、螺丝刀、软锤与硬锤。Waila 可隔门显示目标名称、维度、生物血量、机器进度以及受支持机器的储能量（GT 与 AE2 储能需验证归属）。
- **跨维度界面**：支持跨维度打开箱子、陷阱箱、末影箱、漏斗、发射器、投掷器、熔炉、工作台、铁砧及 Et Futurum Requiem 方块。退出潜行后**空手右击**可打开受支持的模组机器界面（已于 **GTNH 2.9.2** 实测）：

| 模组 | 已验证的远端界面与说明 |
| --- | --- |
| GregTech | LV 研磨机、压缩机、电炉、合金炉、卷板机、提取机、车床、线材轧机、离心机（启用 ModularUI 2、无覆盖板且未开启私人访问的标准配方机器）。 |
| Ender IO | SAG 磨粉机与合金炉，含红石控制、侧面 IO 配置与熔炼模式。 |
| 应用能源 2 | 压印器、高级压印器、谐振仓、水晶生长仓、陨石箱子、物质聚合器、分子装配室、ME 量子链接仓与空间 IO 端口。ME 终端与线缆部件需本地区块已加载。 |

#### 导管接口与传送石碑

- **Ender IO 2.10.55–2.10.56 搭配 EnderCore 0.5.15**。隔门右击外部接口可配置对应方向。手持兼容扳手潜行左击导管束可选择方向，只有一个外部接口时直接打开。设置与过滤器修改作用于出口所在世界的选定接口。
- **Waystones-X**。隔门右击石碑的上半部或下半部均可。未命名的石碑先命名，已命名的石碑首次点击激活，再次右击选择目的地，也可潜行右击直接打开列表。选点时需保持原传送门路径有效，石碑仍在触及范围内。目的地、经验费用和冷却由 Waystones-X 处理。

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
