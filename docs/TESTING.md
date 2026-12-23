# Snowy 测试清单

版本：`1.1.0`  
环境：Minecraft 26.4、Fabric Loader 0.20.1、Fabric API `0.169.3+26.4`、Java 25。

测试前建议：

- 使用独立测试世界；
- 备份世界；
- 不要用 `random_tick_speed=300` 长时间测试；
- 测试完成后把 `random_tick_speed` 调回 3。

---

## 1. 构建

```bash
./gradlew clean build
```

预期：

- `build/libs/snowy-1.1.0.jar` 生成；
- 没有编译错误；
- Mixin 配置打包正确。

---

## 2. 基础降雪：逐层增加

```mcfunction
/gamerule random_tick_speed 100
/gamerule max_snow_accumulation_height 8
```

在沙漠、平原、雪原分别观察：

- 地面雪层从 0 → 1 → 2 → … 逐渐增加；
- 不是某次事件直接跳到当前全球雪龄对应的高度；
- 7 层变 8 层时变成细雪；
- 细雪上方继续出现雪层。

可用测试平台：

```mcfunction
/fill 0 100 0 0 110 0 minecraft:air
/setblock 0 100 0 minecraft:dirt
/setblock 0 101 0 minecraft:poppy
```

每隔几秒检查 `0 102 0` 的雪层：

```mcfunction
/execute if block 0 102 0 minecraft:snow[layers=1] run say LAYER1
/execute if block 0 102 0 minecraft:snow[layers=2] run say LAYER2
/execute if block 0 102 0 minecraft:powder_snow run say POWDER
```

预期：层数一次只增加 1 层，直到 8 层转细雪。

---

## 3. 草和花不被替换

花需要放在有效支撑方块上（`dirt` / `grass_block`），否则会被原版方块更新移除，这不是模组问题。

```mcfunction
/setblock 1 100 0 minecraft:dirt
/setblock 1 101 0 minecraft:short_grass
/setblock 2 100 0 minecraft:dirt
/setblock 2 101 0 minecraft:poppy
```

等待降雪/补雪后检查：

```mcfunction
/execute if block 1 101 0 minecraft:short_grass run say GRASS_PRESERVED
/execute if block 1 102 0 minecraft:snow run say SNOW_ABOVE_GRASS
/execute if block 2 101 0 minecraft:poppy run say POPPY_PRESERVED
/execute if block 2 102 0 minecraft:snow run say SNOW_ABOVE_POPPY
```

预期：

- 草和花仍然存在；
- 雪出现在它们上方；
- 不是把草/花替换成雪；
- 雪层逐层增加，不出现每层一个单层雪的堆叠。

### 3.1 雪柱检查

高雪龄或高随机刻速度下等待目标超过 8 层，然后检查：

```mcfunction
/execute if block 2 102 0 minecraft:powder_snow run say POPPY_COLUMN_POWDER_102
/execute if block 2 103 0 minecraft:powder_snow run say POPPY_COLUMN_POWDER_103
/execute if block 2 104 0 minecraft:snow run say POPPY_COLUMN_SNOW_104
```

预期：

- 102/103 是连续的细雪方块；
- 最上方是一个层数 1–8 的雪层；
- 不会出现每一层都是 `snow[layers=1]` 的独立方块堆叠。

---

## 4. 非完整方块

```mcfunction
/setblock 3 100 0 minecraft:stone
/setblock 3 101 0 minecraft:oak_slab
/setblock 4 100 0 minecraft:stone
/setblock 4 101 0 minecraft:oak_fence
/setblock 5 100 0 minecraft:dirt
/setblock 5 101 0 minecraft:tall_grass[half=lower]
/setblock 5 102 0 minecraft:tall_grass[half=upper]
```

等待补雪后检查：

```mcfunction
/execute if block 3 102 0 minecraft:snow run say SLAB_SNOW
/execute if block 4 102 0 minecraft:snow run say FENCE_SNOW
/execute if block 5 101 0 minecraft:tall_grass[half=lower] run say TALL_GRASS_LOWER
/execute if block 5 102 0 minecraft:tall_grass[half=upper] run say TALL_GRASS_UPPER
/execute if block 5 103 0 minecraft:snow run say TALL_GRASS_SNOW
```

`snowAllSurfaces=true` 时预期可以出现雪层；视觉上可能悬浮在非完整方块上方。

---

## 5. 下界与岩浆

### 5.1 下界基岩顶不再补雪

```mcfunction
/execute in minecraft:the_nether run forceload add 0 0
```

等待补雪后检查：

```mcfunction
/execute in minecraft:the_nether run execute if block 0 128 0 minecraft:powder_snow run say NETHER_ROOF_POWDER
/execute in minecraft:the_nether run execute if block 0 128 0 minecraft:snow run say NETHER_ROOF_SNOW
```

预期：基岩顶上方 **不应** 因加载采样而生成新的雪/细雪。已有旧雪不会自动移除。

### 5.2 下界地形表面

加载一个新的下界区块，在下界地形表面（基岩顶下方）采样：

- 应有雪/细雪；
- 不同列高度可有自然差异；
- 不应全部集中在 y=128 附近的基岩顶。

### 5.3 下界花草上方雪柱

```mcfunction
/execute in minecraft:the_nether run fill 0 100 0 0 110 0 minecraft:air
/execute in minecraft:the_nether run setblock 0 100 0 minecraft:dirt
/execute in minecraft:the_nether run setblock 0 101 0 minecraft:poppy
```

等待几层雪后检查：

```mcfunction
/execute in minecraft:the_nether run execute if block 0 101 0 minecraft:poppy run say NETHER_POPPY
/execute in minecraft:the_nether run execute if block 0 102 0 minecraft:powder_snow run say NETHER_POWDER_102
/execute in minecraft:the_nether run execute if block 0 103 0 minecraft:snow run say NETHER_SNOW_103
```

预期：雪在 102/103 连续成柱，不再出现 102、103、104 各自一个单层雪的堆叠。

### 5.4 岩浆表面

```mcfunction
/execute in minecraft:the_nether run setblock 10 100 10 minecraft:netherrack
/execute in minecraft:the_nether run setblock 10 101 10 minecraft:lava
```

等待玩家附近降雪/补雪后检查：

```mcfunction
/execute in minecraft:the_nether run execute if block 10 102 10 minecraft:snow run say NETHER_LAVA_SNOW
```

预期：

- 岩浆上方的雪不会立即因光照融化；
- 客户端安装时，下界可以看到围绕摄像机的雪柱。

---

## 6. 新加载区块的随机分布

1.1.0 不再把所有新加载列铺成同一高度，而是按 `Poisson(全球雪龄)` 采样。测试目标不是“所有列相同”，而是“分布与常加载区块相似”。

### 6.1 准备雪龄

1. 新世界设置较高随机刻速度，让雪龄增长到约 8–20；
2. 然后可以把随机刻速度调低或调 0，冻结雪龄，便于比较。

```mcfunction
/gamerule random_tick_speed 100
/forceload add 0 0
```

等待一段时间后：

```mcfunction
/gamerule random_tick_speed 0
```

### 6.2 常加载区块

在出生区块采样 16 列，记录每列雪层总数。预期：

- 高度不完全相同；
- 平均高度接近雪龄；
- 存在自然的厚薄差异。

### 6.3 新加载区块

```mcfunction
/forceload add 3200 1600
```

等待 5–10 秒后，在同一新加载区块采样 16 列：

- 高度应不完全相同；
- 平均值应与常加载区块接近；
- 不应出现“所有列都正好等于同一个目标高度”；
- 低雪龄时允许部分列为 0 层雪。

### 6.4 快速移动

使用鞘翅/高速移动穿过新区域，观察前方新加载区块：

- 靠近玩家的区块应优先补雪；
- 极端高速下仍可能短暂看到未补雪区块；
- 停止移动后，延迟复查和 urgent 队列应在数秒内补齐；
- 不应长期保留完全无雪的新区块。

### 6.5 区块缺失列

新生成区块可能因为世界生成尚未完成而暂时采样失败。延迟复查会自动补齐：

- 观察日志/方块，等待 40 tick 的复查；
- 如果仍有列低于采样目标，最多复查 10 次；
- 不需要手动重载区块。

---

## 7. 调整随机刻速度

1. 记录当前雪龄平均值（约等于常加载区块的雪层均值）；
2. 将 `random_tick_speed` 从 100 改为 3；
3. 立即加载一个新区块；
4. 新区块的雪层均值应延续当前雪龄，而不是按旧公式回退到接近 0，也不是按新速度把历史重算成极高雪柱。

```mcfunction
/gamerule random_tick_speed 3
/forceload add 4000 1600
```

---

## 8. 重启保留雪龄

1. 让雪龄增长到明显大于 0；
2. 停止服务器并重新启动；
3. 启动日志应显示 `Global snow age is ... layers`；
4. 新加载区块应延续之前的雪龄分布，而不是从 0 开始。

---

## 9. 配置与兼容

- 确认旧配置 `configVersion=4` 迁移到 `5`；
- 确认迁移后 `globalSnow=false`，常加载区块恢复原版逐层降雪；
- 将 `globalSnow` 设为 true，确认周期补雪仍然每列只加一层；
- 将 `snowAllSurfaces` 设为 false，确认非完整方块不再获得雪层；
- 将 `globalCatchUpMaxLayers` 设为 8，确认自然降雪和新区块采样都不超过一格细雪；
- 将 `enabled` 设为 false，确认恢复原版天气/积雪行为；
- 安装 Sodium/Iris 等客户端模组进行渲染兼容测试；
- 与 Serene Seasons / Ecliptic Seasons 等天气模组做冲突测试。

---

## 10. 性能观察

- 观察 `seedChunksPerTick=1` 时的服务端 tick 时间；
- 新区块加载会执行 16×16 列的表面扫描和 Poisson 采样；
- 雪龄低于 256 时精确采样，高于 256 时使用正态近似；
- `globalSnow=false` 时没有周期补雪开销；
- 开启 `globalSnow` 后观察 `globalSnowColumnsPerChunk` 对 tick 时间的影响；
- 新建区块补雪失败时会有最多 10 次延迟复查，观察其对 tick 时间的影响；
- 若出现 watchdog 或长时间 GC，降低 `seedChunksPerTick`、`snowAccumulationSpeed`，并保持 `globalSnow=false`。
