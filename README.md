# Snowy

Fabric 26.4 模组：让所有维度、所有群系持续降雪，积雪堆满一格后变成细雪，并让新加载区块按持久化全球雪龄补到与常加载区块相同的随机分布。

- 版本：`1.1.0`
- Minecraft：`26.4`
- Fabric Loader：`0.20.1`
- Fabric API：`0.169.x+26.4`
- Java：`25`

> 客户端和服务端都需要安装。只安装服务端时，原版客户端看不到暖群系、下界和末地的完整雪效果。

---

## 1. 功能概览

- 主世界、下界、末地以及自定义维度都视为持续降雪；
- 沙漠、恶地、海洋、下界、末地等所有群系都按雪处理；
- 所有群系基础温度设为 `-0.5F`，水面会结冰；
- 雪可以在所有非流体方块表面堆积；
- 草、花、高草等方块不会被雪替换，雪会落在它们上方；
- 台阶、栅栏、墙等非完整方块上方也可以积雪；
- 雪层达到 7 层后再增加一层时转换为细雪；
- 细雪上方可以继续堆雪，形成无限向上的雪柱；
- 下界岩浆表面也可以积雪；
- 已加载区块保持原版式随机逐层降雪；
- 全球雪龄持久化保存，所有维度共享；
- 新加载区块的每一列按全球雪龄生成与常加载区块同分布的积雪高度；
- 可选开启额外的周期补雪（默认关闭）。

---

## 2. 安装

1. 安装 Minecraft 26.4。
2. 安装 Fabric Loader `0.20.1`。
3. 安装 Java 25。
4. 将 Fabric API `0.169.x+26.4` 和 `snowy-1.1.0.jar` 放入客户端与服务端的 `mods/` 目录。
5. 首次启动后生成 `config/snowy.json`。

发布包内容：

```text
snowy-1.1.0/
├── snowy-1.1.0.jar
├── snowy-1.1.0-sources.jar
├── README.md
├── SHA256SUMS
├── config/snowy.json
└── docs/
```

也可从 GitHub Releases 下载完整压缩包和构建产物。

---

## 3. 积雪行为

### 3.1 雪落在方块上方

雪的目标位置会从表面方块继续向上寻找空气：

```text
石头
  └── 花 / 草 / 高草
        └── 雪层 / 细雪
```

因此：

- 花、草、高草不会被替换；
- 雪会出现在它们上方；
- 台阶、栅栏、墙等方块上方也可以有雪；
- 雪层以任意非空气、非流体方块为支撑，因此可以在这些非完整方块上方存在；
- 已有雪柱会在顶部继续补，不会在每一层上方重复生成新的单层雪。

### 3.2 从雪到细雪

- 雪层方块最多 8 层；
- 7 层雪再增加一层时，不生成第 8 层雪，而是变成细雪方块；
- 细雪是完整方块，上方可以继续生成雪；
- 雪再次堆满 8 层后继续变成细雪，因此可以无限向上堆叠。

### 3.3 原版式逐层降雪

已加载区块的普通降雪恢复为原版逻辑：

- 每次降水事件只给一列增加 **1 层**雪；
- 雪会在不同列上随机出现，形成自然的厚薄差异；
- 不会因为全球雪龄而一次把整列补满；
- `globalCatchUpMaxLayers > 0` 时，自然降雪也会在达到该上限后停止增加。

### 3.4 低温与水面

`coldAllBiomes=true` 时：

- 所有群系基础温度为 `-0.5F`；
- 水面在暗处会结冰；
- 雪可以落在冰面上；
- 与雪相关的低温效果会覆盖原本温暖的群系。

### 3.5 下界与岩浆

- 下界维度被视为持续降雪；
- 不再在基岩顶放置积雪；补雪从基岩顶下方开始扫描；
- 下界地形表面会按全球雪龄/自然降雪规则产生积雪；
- 玩家附近的下界地形表面会按表面搜索规则产生积雪；
- 岩浆表面允许雪层存在，并避免岩浆光照导致雪立即融化；
- 客户端在基岩顶下方也会渲染雪柱，视觉上可能穿过基岩顶。

---

## 4. 全球雪龄与新加载区块

### 4.1 持久化雪钟

全球雪龄作为世界存档数据保存：

```text
<world>/dimensions/minecraft/overworld/data/snowy/snow_age.dat
```

每个服务端 tick 按当前参数累加：

```text
每 tick 增加层数 =
    random_tick_speed
    × snowAccumulationSpeed
    / (48 × 256)
```

这个值等于原版随机降雪在每一列上的**平均事件数**：

- 每个区块每个 tick 的降雪采样次数约为 `random_tick_speed × snowAccumulationSpeed / 48`；
- 每次采样随机选择 256 列中的一列；
- 因此每列每 tick 的期望事件数为 `random_tick_speed × snowAccumulationSpeed / (48 × 256)`。

因此：

- 调整 `random_tick_speed` 或 `snowAccumulationSpeed` 只影响之后；
- 服务器重启后雪龄保留；
- 所有维度共享同一个雪龄；
- `/time set` 不会改变雪龄。

### 4.2 常加载区块

常加载区块继续走原版随机降水：

- 每次事件只加 1 层；
- 经过雪龄 `A` 后，单列的雪层数近似服从 `Poisson(A)` 分布；
- 所以同一区块的不同列本来就会有自然的厚薄差异；
- 这种差异是原版行为，不再被强制抹平。

### 4.3 新加载区块

新加载区块不会简单地把所有列都铺成同一个高度。每列会根据以下信息计算一次：

- 当前全球雪龄 `A`；
- 世界种子；
- 该列的 `x/z` 坐标。

计算过程等价于：

```text
以该列坐标生成一个确定性的随机源
从指数分布生成事件间隔
统计在雪龄 A 之前发生了多少次降雪事件
```

得到的结果服从 `Poisson(A)`，与常加载区块连续随机降雪后的分布一致。因此：

- 新加载区块会有和常加载区块类似的、自然的雪高差异；
- 不会出现“所有列高度完全相同”的整齐雪面；
- 新加载区块仍可能因为随机性出现一些没有雪的列；
- 已有积雪不会被降低，只会在低于目标分布时补到对应高度；
- 全球追平上限生效时，新加载区块的采样值也会被截断到该上限。

### 4.4 可选周期补雪

`globalSnow` 默认关闭。

开启后，所有维度中已加载的区块会按 `globalSnowIntervalTicks` 周期额外补雪：

- 每次处理 `globalSnowColumnsPerChunk` 个列；
- 每次仍然只增加 1 层；
- 这不是原版行为，只是可选的加速/保底功能；
- 开启后常加载区块的雪会比新加载区块的统计值略高。

不开启时：

- 已加载区块完全按原版随机逐层降雪；
- 新加载区块按全球雪龄的分布补雪；
- 未加载区块在重新加载时按全球雪龄补到对应分布。

### 4.5 未加载区块

Minecraft 不会 tick 未加载区块。完全离线的区块无法实时修改，这是原版机制限制。

当前方案是：

- 未加载区块在重新加载时按全球雪龄采样补雪；
- 不会为了全球同步强制加载整个世界的所有区块。

---

## 5. 配置

首次启动生成 `config/snowy.json`：

```json
{
  "configVersion": 5,
  "enabled": true,
  "convertFullSnow": true,
  "forceMaxSnowHeight": true,
  "snowInCeilingDimensions": true,
  "renderSnowInCeilingDimensions": true,
  "coldAllBiomes": true,
  "snowOnLava": true,
  "ignoreBlockLight": true,
  "snowAllSurfaces": true,
  "globalSnow": false,
  "seedLoadedChunks": true,
  "globalCatchUp": true,
  "globalCatchUpMaxLayers": 0,
  "globalSnowIntervalTicks": 20,
  "globalSnowColumnsPerChunk": 2,
  "seedChunksPerTick": 1,
  "snowAccumulationSpeed": 3,
  "ceilingSearchRadius": 128,
  "disableThunder": true
}
```

| 配置项 | 默认值 | 说明 |
|---|---:|---|
| `configVersion` | `5` | 配置迁移版本 |
| `enabled` | `true` | 总开关 |
| `convertFullSnow` | `true` | 8 层雪转换为细雪 |
| `forceMaxSnowHeight` | `true` | 启动时将 `max_snow_accumulation_height` 设为 8 |
| `snowInCeilingDimensions` | `true` | 下界等有天花板维度使用玩家附近表面搜索 |
| `renderSnowInCeilingDimensions` | `true` | 客户端在有天花板维度围绕摄像机渲染雪柱 |
| `coldAllBiomes` | `true` | 所有群系低温、水面结冰 |
| `snowOnLava` | `true` | 允许岩浆表面及其上方积雪 |
| `ignoreBlockLight` | `true` | 忽略方块光照限制，持续积雪不因光照融化 |
| `snowAllSurfaces` | `true` | 所有非流体方块表面可积雪 |
| `globalSnow` | `false` | 可选的周期补雪；开启后不是原版事件率 |
| `seedLoadedChunks` | `true` | 区块加载时按全球雪龄采样补雪 |
| `globalCatchUp` | `true` | 使用持久化全球雪龄为新区块采样 |
| `globalCatchUpMaxLayers` | `0` | 雪层上限；`0` 为不限制，只受世界高度限制 |
| `globalSnowIntervalTicks` | `20` | 可选周期补雪间隔 |
| `globalSnowColumnsPerChunk` | `2` | 可选周期补雪每次处理的列数 |
| `seedChunksPerTick` | `1` | 每 tick 处理的区块加载补雪数量 |
| `snowAccumulationSpeed` | `3` | 雪龄增长倍率，1–48 |
| `ceilingSearchRadius` | `128` | 下界寻找玩家的半径 |
| `disableThunder` | `true` | 关闭雷暴/闪电 |

### 5.1 全局追平上限

默认：

```json
"globalCatchUpMaxLayers": 0
```

表示不限制，只受世界高度限制。

如果希望每个表面最多只堆一格细雪：

```json
"globalCatchUpMaxLayers": 8
```

设置后：

- 常加载区块的自然降雪在达到上限后停止；
- 新加载区块的 Poisson 采样值也会被截断到上限；
- 已有更高的雪柱不会降低。

### 5.2 老世界升级

0.2.1 及更早版本没有“按 Poisson 分布采样新区块”的逻辑。首次升级到 1.1.0 时：

- 如果存档中没有雪龄文件，会按当时的 `gameTime`、随机刻速度和雪速初始化一次雪龄；
- 已有雪柱不会降低；
- 旧版本可能留下“每层一个单层雪”的雪堆，不会被主动拆除或压缩；
- 验证新行为建议使用新世界。

### 5.3 性能

- `seedChunksPerTick=1` 表示每 tick 只处理一个区块的加载补雪；
- 新加载区块的每列需要计算 Poisson 采样；雪龄低于 256 时使用精确的事件间隔模拟，雪龄更高时使用正态近似；
- `globalSnow` 默认关闭；开启后才会产生周期补雪开销；
- 不要用 `random_tick_speed=300` 这类极端参数长时间测试；
- 若卡顿，优先降低 `seedChunksPerTick`、`snowAccumulationSpeed`，或保持 `globalSnow=false`。

---

## 6. 兼容性与限制

- **双端模组**：客户端安装用于雪柱渲染；服务端安装用于积雪和方块状态转换。
- **原版客户端**：可以看到服务端产生的方块变化，但看不到暖群系/下界/末地的完整雪柱。
- **下界雪柱**：为了在无天空维度显示雪，客户端会围绕摄像机渲染雪柱，视觉上可能穿过基岩顶。
- **未加载区块**：不会实时 tick，只能在加载时按全球雪龄采样追平。
- **快速移动**：靠近玩家的区块会优先处理，并在小时间预算内尽量补多个区块；极端高速移动仍可能短暂看到未补雪区块。
- **细雪危险**：细雪会让实体陷入并冷冻，测试前请备份世界。
- **无限雪柱**：会持续长高，可能遮挡建筑、增加存档体积和方块更新。
- **其他天气/群系模组**：可能与 Serene Seasons、Ecliptic Seasons 等修改天气/群系的模组冲突。
- **新加载区块是统计一致，不是逐列历史一致**：它按相同分布重新采样，不记录每一列在未加载期间本来会经历的精确随机序列。

---

## 7. 开发

```bash
./gradlew build
./gradlew runClient
./gradlew runServer
```

需要 Java 25。

构建产物：

```text
build/libs/snowy-1.1.0.jar
build/libs/snowy-1.1.0-sources.jar
```

详细实现说明见：

- [PLAN.md](PLAN.md) — 原始设计与原版机制分析
- [docs/DESIGN.md](docs/DESIGN.md) — 当前实现架构、Mixin 与全球补雪算法
- [docs/TESTING.md](docs/TESTING.md) — 测试清单
- [docs/CHANGELOG.md](docs/CHANGELOG.md) — 版本变更

---

## 8. 已知问题

- 老世界第一次升级时，雪龄会按旧公式初始化一次；如果旧世界运行时间很长，第一次加载新区域可能产生很高的雪柱。
- 旧版本产生的单层雪堆不会被主动拆除或压缩，只会在顶部继续补到目标；验证新行为建议使用新世界。
- 新加载区块使用确定性随机源按 Poisson 分布采样，与常加载区块统计一致，但不复现每一列在未加载期间的精确随机历史。
- 在有天花板维度中，雪柱可能显示在基岩顶下方并穿透部分结构；基岩顶本身不再产生新积雪。
- 极端快速移动时，区块补雪仍可能短暂落后；靠近玩家的区块会优先处理。
- 雪层支撑被放宽到所有非空气、非流体方块；部分非完整方块上方的雪可能看起来悬浮。
- 开启 `globalSnow` 后，常加载区块会获得额外降雪事件，整体高度会高于新加载区块的统计值。
