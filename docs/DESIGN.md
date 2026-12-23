# Snowy 实现设计

版本：`1.1.0`  
目标：Minecraft 26.4 + Fabric Loader 0.20.1 + Fabric API 0.169.3+26.4。

本文说明当前代码结构、Mixin 注入点、全球雪龄算法和边界行为。用户安装/配置请看 [README.md](../README.md)。

---

## 1. 总体结构

```text
src/main/java/dev/laffey/snowy/
├── Snowy.java                 入口，加载配置、注册服务器和全局补雪
├── SnowyConfig.java           JSON 配置 + 配置版本迁移
├── SnowySnowAge.java          持久化全球雪龄（SavedData）
├── SnowySnowClock.java        雪龄初始化、每 tick 累加、新区块采样
├── SnowyServer.java           服务器启动时设置 max_snow_accumulation_height
├── SnowyPlacement.java        表面查找、逐层积雪、新区块补雪
├── SnowyGlobalSnow.java       区块加载队列、延迟复查、可选周期补雪
└── mixin/
    ├── BiomeMixin.java
    ├── LevelMixin.java
    ├── ServerLevelMixin.java
    └── SnowLayerBlockMixin.java

src/client/java/dev/laffey/snowy/client/
├── SnowyClient.java
└── mixin/WeatherEffectRendererMixin.java
```

---

## 2. Mixin 清单

### 2.1 `LevelMixin`

目标类：`net.minecraft.world.level.Level`

| 方法 | 注入 | 作用 |
|---|---|---|
| `canHaveWeather()` | HEAD | 返回 `true`，让所有维度都允许天气 |
| `getRainLevel(float)` | HEAD | 服务端返回 `1.0F`，客户端仍使用服务端同步值 |

`canHaveWeather` 在所有维度为 true 后，`isRaining()` 在雨量足够时也会为 true。

### 2.2 `ServerLevelMixin`

目标类：`net.minecraft.server.level.ServerLevel`

| 方法 | 注入 | 作用 |
|---|---|---|
| `advanceWeatherCycle()` | HEAD + cancel | 固定 `rainLevel=1`，可选关闭雷暴，停止原版天气循环 |
| `tickChunk(LevelChunk, int)` | `@ModifyConstant(48)` | 把降雪采样常数 `48` 改为 `48 / snowAccumulationSpeed`，改变原版随机降雪事件频率 |
| `tickPrecipitation(BlockPos)` | HEAD + cancel | 交给 `SnowyPlacement.tickAt` 处理 |

### 2.3 `BiomeMixin`

目标类：`net.minecraft.world.level.biome.Biome`

| 方法 | 注入 | 作用 |
|---|---|---|
| `getPrecipitationAt(BlockPos, int)` | HEAD | 始终返回 `SNOW` |
| `getBaseTemperature()` | HEAD | `coldAllBiomes=true` 时返回 `-0.5F` |

不修改群系 JSON 的 `climateSettings.temperature`，因此草/树叶颜色等依赖原始温度字段的视觉属性不会被这个 Mixin 改变。

### 2.4 `SnowLayerBlockMixin`

目标类：`net.minecraft.world.level.block.SnowLayerBlock`

| 方法 | 注入 | 作用 |
|---|---|---|
| `canSurvive(BlockState, LevelReader, BlockPos)` | HEAD | 允许雪在粉雪、岩浆以及任意非空气非流体方块上方存在 |
| `randomTick(...)` | HEAD | 8 层雪转细雪；`ignoreBlockLight` 时取消融化 |

### 2.5 `WeatherEffectRendererMixin`（client）

目标类：`net.minecraft.client.renderer.WeatherEffectRenderer`

| 方法 | 注入 | 作用 |
|---|---|---|
| `extractRenderState` 中的 `ClientLevel.getHeight(MOTION_BLOCKING, x, z)` | `@ModifyExpressionValue` | 有天花板维度改为围绕摄像机 Y 渲染雪柱 |

---

## 3. 积雪放置流程

### 3.1 普通降雪 `tickAt`

`SnowyPlacement.tickAt(level, pos, config, playerAnchored)`：

1. 计算目标方块位置 `topPos`；
2. 获取下方方块 `belowPos` 和群系；
3. `biome.shouldFreeze(belowPos)` 为 true 时放冰；
4. 如果正在下雪：
   - 读取 `max_snow_accumulation_height`；
   - 如果启用了 `globalCatchUpMaxLayers` 且该列已达到上限，则不再增加；
   - 否则调用 `addSnow(..., 1, ...)`，只增加一层；
5. 处理下方方块的降水行为（炼药锅等）。

关键点：普通降雪**不再**一次补到全球目标，保持原版随机逐层行为。

### 3.2 表面查找

根据维度类型分两种：

- **无天花板维度**（主世界、末地、自定义无天花板维度）：
  - 使用 `Heightmap.Types.MOTION_BLOCKING` 找表面；
  - `resolveTop` 处理雪/粉雪柱；
  - 遇到可替换/非固体植物时向上提升，雪放在植物上方；
  - 如果高度图暂时过期（新生成区块常见），回退到从世界顶部向下扫描；
  - 向下扫描时，如果某个空气方块的正下方是雪/细雪，不会把它当成新表面，而是继续向下找到雪柱本身，避免在已有雪层上方再生成一层。
- **有天花板维度**（下界等）：
  - 从 `minY + logicalHeight - 2` 向下扫描（下界为 y=126），即基岩顶下方；
  - 不再给基岩顶补雪，避免所有采样雪都堆在屋顶；
  - 找到可积雪的地形表面/现有雪柱；
  - 玩家附近的自然降雪扫描也会把起点限制在这个高度以内。

### 3.3 向上提升

`resolveTop(level, base, config)` 在 `snowAllSurfaces=true` 时：

- 如果 base 是雪/粉雪：交给 `snowTarget`，沿完整雪/细雪柱向上找到顶部不足 8 层的雪层，或完整柱子上方的空气；
- 如果 base 是可替换或非固体非流体方块（花、草、高草、台阶上方空气等）：
  - 从 `base.above()` 开始向上；
  - 如果遇到雪/粉雪，立即交给 `snowTarget`，在现有雪柱上继续加层；
  - 跳过连续的非固体/可替换方块；
  - 返回最上方的空气位置。

这样雪会落在整株植物的上方，而不是替换植物；也不会在每一层雪上方重复生成新的单层雪。

### 3.4 可放置判定

`canSnowAt` 只接受：

- 空气；
- 已有雪层。

`canPlacePowder` 只接受空气。

因此降雪不会主动替换任何非雪方块。

雪层下方的支撑由 `SnowLayerBlockMixin.canSurvive` 放宽：

- 粉雪 → true；
- 岩浆 → true（受 `snowOnLava` 控制）；
- `snowAllSurfaces=true` 时，任意非空气且非流体方块 → true。

---

## 4. 全球雪龄与新区块采样

### 4.1 持久化雪钟

雪龄保存在主世界存档数据中：

```text
<world>/dimensions/minecraft/overworld/data/snowy/snow_age.dat
```

由 `SnowySnowAge`（`SavedData`）管理：

```java
double age; // 单位：列平均降雪事件数 / 层数
```

每个服务端 tick 在 `SnowySnowClock.tick` 中累加：

```java
int tickSpeed = overworld.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
double speed = clamp(config.snowAccumulationSpeed, 1, 48);
double layersPerTick = tickSpeed * speed / (48.0 * 256.0);
age += layersPerTick;
```

推导：

- 每个 chunk 每个 tick 的降雪采样次数约为 `tickSpeed * speed / 48`；
- 每次采样随机选择 256 列中的一列；
- 因此每列每 tick 的期望降雪事件数为 `tickSpeed * speed / (48 * 256)`。

与旧实现的区别：

- 不再用 `gameTime × 当前速度` 反推全部历史；
- 调整随机刻速度只影响之后的累加；
- 服务器重启后雪龄保留；
- `/time set` 不影响雪龄。

### 4.2 常加载区块的分布

常加载区块使用原版随机降水：

- 每次事件只加一层；
- 单列的事件数近似服从 `Poisson(age)`；
- 不同列自然会有高度差异；
- `globalCatchUpMaxLayers > 0` 时事件数被截断到该上限，分布为 `min(Poisson(age), cap)`。

### 4.3 新加载区块采样 `seedTargetLayers`

`SnowySnowClock.seedTargetLayers(level, x, z, config)` 为每一列计算一次性目标：

1. 读取当前雪龄 `age`；
2. 计算世界高度上限，以及可选的 `globalCatchUpMaxLayers`；
3. 用世界种子 + 列坐标生成确定性随机源；
4. `age < 256` 时：
   - 从指数分布生成事件间隔；
   - 统计在 `age` 之前发生的事件数；
   - 结果精确服从 `Poisson(age)`；
5. `age >= 256` 时：
   - 使用正态近似 `round(age + z * sqrt(age))`；
   - 避免每列循环 `age` 次；
6. 结果截断到世界高度 / 配置上限。

因此：

- 新加载区块按与常加载区块相同的分布生成雪高；
- 会出现自然的厚薄差异，而不是所有列同一高度；
- 一些列可能是 0 层雪，这符合低雪龄/随机分布；
- 重载区块时只会在现有积雪低于采样值时补雪，不会降低已有积雪。

`SnowyPlacement.seedChunk`：

1. 遍历区块 16×16 列；
2. `findTopInColumn` 找到目标表面；
3. 按低温规则结冰；
4. 计算该列 `seedTargetLayers`；
5. `countSnowLayers` 统计已有层数；
6. 低于目标时用 `addSnow` 补到目标；
7. 返回是否所有列都达到采样目标，供延迟复查使用。

### 4.4 可选周期补雪

`globalSnow` 默认 **false**。

开启后，`SnowyGlobalSnow` 每 `globalSnowIntervalTicks` 遍历所有维度：

- 使用 `ChunkMap.forEachReadyToSendChunk`；
- 每个区块处理 `globalSnowColumnsPerChunk` 个列；
- 每列调用 `tickAt`，仍然只加一层。

这不是原版事件率，只是可选的加速/保底功能；开启后常加载区块整体会略高于新加载区块的统计值。

### 4.5 区块加载队列与延迟复查

区块加载有两个入口：

- `ServerChunkEvents.CHUNK_LOAD`；
- `ServerChunkEvents.FULL_CHUNK_STATUS_CHANGE` 到 `FULL` / `BLOCK_TICKING`。

队列行为：

- 使用 `LinkedHashMap` 按维度 + 区块坐标去重；
- 每 tick 最多成功处理 `seedChunksPerTick` 个普通区块；
- 区块进入 `BLOCK_TICKING` 时标记为 **urgent**（通常意味着玩家就在附近），排到队首；
- urgent 区块可以在 5ms 的小时间预算内额外处理，减少快速移动时漏补雪；
- `getChunkNow` 拿不到区块时延迟重试，最多 200 次，不直接丢弃；
- 扫描上限 `max(16, seedChunksPerTick * 8)`，避免队首不可用区块阻塞其它区块；
- 每个区块成功后调用 `seedChunk`。

新建区块可能在生成完成前就被补雪，表现为某些列没有达到采样目标。为此：

- `seedChunk` 返回 `complete`；
- 成功后至少安排一次 40 tick 后的复查；
- 未完成时最多复查 10 次，每次间隔 40 tick；
- 复查成功后移除，失败则继续，直到次数用完；
- 区块卸载时清除待处理队列和复查队列。

---

## 5. 配置迁移

当前 `configVersion = 5`。

`SnowyConfig.load()` 在读取 JSON 后调用 `upgrade`：

- `configVersion < 3` 时启用 0.2.0 的新功能默认值；
- `configVersion < 4` 时把旧默认 `globalSnowColumnsPerChunk=2` 升到 `8`；
- `configVersion < 5` 时：
  - `globalSnow=false`，恢复原版式逐层降雪；
  - 如果 `globalSnowColumnsPerChunk` 仍是 8，降回 `2`；
  - `configVersion=5`。

---

## 6. 客户端

### 6.1 降水类型

`BiomeMixin.getPrecipitationAt` 双端生效，客户端 `ClientLevel.getPrecipitationAt` 会返回 `SNOW`。

### 6.2 雪柱渲染

原版 `WeatherEffectRenderer` 使用 `MOTION_BLOCKING` 高度图决定雪柱上下边界。

有天花板维度（下界）中，该高度图顶部是基岩顶，雪柱会跑到玩家头顶远处。`WeatherEffectRendererMixin` 将高度查询替换为摄像机 Y，使雪柱围绕摄像机渲染：

```text
y0 = cameraY - weatherRadius
y1 = cameraY + weatherRadius
```

### 6.3 天气同步

服务端 `LevelMixin.getRainLevel` 返回 1；`PlayerList.sendLevelInfo` 在玩家加入/切换维度时发送雨量包。客户端仍使用服务端同步的 `rainLevel`，因此不需要在客户端强制全局下雨。

---

## 7. 边界与已知问题

1. **未加载区块不能 tick**  
   区块加载时按雪龄采样追平；不强制加载全世界。

2. **新加载区块是统计一致**  
   使用确定性随机源按 `Poisson(age)` 采样，与常加载区块分布一致，但不记录每一列在未加载期间的精确随机历史。

3. **可选周期补雪会改变事件率**  
   `globalSnow=true` 时会在原版随机降水之外额外加雪，常加载区块整体略高。

4. **下界基岩顶不再补雪**  
   扫描从基岩顶下方开始；已有屋顶积雪不会被自动移除。

5. **全球追平默认不设上限**  
   `globalCatchUpMaxLayers=0` 时按雪龄采样，旧世界可能生成高雪柱。可设为 `8` 限制为一格细雪。

6. **老世界首次升级**  
   没有雪龄文件时，会按当时的游戏时间、随机刻速度和雪速初始化一次雪龄；已有雪柱不会降低。

7. **非完整方块支撑**  
   `snowAllSurfaces` 放宽 `canSurvive`，雪可能悬浮在台阶、栅栏、花等上方。

8. **性能**  
   区块加载补雪会做 16×16 表面扫描和每列采样；`seedChunksPerTick` 用于限流。新建区块最多 10 次延迟复查。

9. **细雪危险**  
   细雪会让实体陷入和冷冻，这是原版机制。

10. **客户端必须安装**  
   服务端生成方块状态；客户端 Mixin 负责雪柱渲染。原版客户端只能看到方块变化。
