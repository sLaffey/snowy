# Snowy：全维度持续降雪 + 积雪转细雪

> 状态：**1.1.0：已迁移到 Minecraft 26.4；原版式逐层降雪、持久化全球雪龄、新区块 Poisson 分布采样、下界地形补雪与 urgent 区块优先补雪已实现，构建通过。**
>
> 注：本文保留最初的设计推导；当前实现细节以 [docs/DESIGN.md](docs/DESIGN.md) 为准。
> 目标版本：Minecraft **26.4**（当前最新稳定版）+ Fabric。

---

## 1. 结论先行

这是一个**很小的 Fabric Mixin mod**，不需要新增方块、物品或世界生成。核心只改 4 个原版行为：

1. **让所有维度都认为“正在下雪”**：绕过原版只有主世界/有天空维度才下雨的限制。
2. **让所有群系都返回“雪”而不是“雨/无降水”**：包括沙漠、下界、末地群系。
3. **让雪层真正堆到 8 层**：原版 26.3 的 `maxSnowAccumulationHeight` 默认是 **1**，必须改成 8。
4. **雪层从 7 层变 8 层时，直接替换成细雪（Powder Snow）**，并允许细雪上方继续堆雪，形成无限向上的雪柱。

推荐做成**双端 mod**（客户端 + 服务端都安装）：

- 服务端负责降雪、积雪、转细雪；
- 客户端负责把“雪”画出来；
- 单人游戏天然满足双端；专用服务器需要玩家也装 mod，否则原版客户端看不到暖群系/下界/末地的雪。

---

## 2. 为什么不是数据包

数据包可以改群系的 `has_precipitation` 和 `temperature`，但会带来明显副作用：

- 把全群系温度改到 0.15 以下，会改变水结冰、草/树叶颜色、生物生成等；本 mod 只通过 Mixin 改 `Biome#getBaseTemperature()`，不直接改群系 JSON，因此不会改变草/树叶颜色等依赖 `climateSettings.temperature` 的视觉属性。
- 下界/末地的 `DimensionType` 本身 `has_skylight=false`，原版天气逻辑不会在这些维度生效；
- 数据包无法实现“雪层第 8 层变细雪”这种方块状态转换。

所以采用 **Fabric + Mixin**，只拦截必要的原版方法，尽量不碰世界生成和群系数据。

---

## 3. 原版 26.3 机制（已核对源码）

### 3.1 天气与降水

`Level`（26.3）：

```java
public boolean canHaveWeather() {
    return this.dimensionType().hasSkyLight()
        && !this.dimensionType().hasCeiling()
        && this.dimension() != END;
}

public boolean isRaining() {
    return this.canHaveWeather() && this.getRainLevel(1.0F) > 0.2;
}

public float getRainLevel(float a) {
    return Mth.lerp(a, this.oRainLevel, this.rainLevel);
}
```

关键点：

- 下界 `hasCeiling=true`，末地被显式排除，所以原版这两个维度**永远不会下雨/下雪**。
- `rainLevel` 是客户端和服务端各自维护的字段；玩家进服时 `PlayerList.sendLevelInfo` 会按当前维度发送 `START_RAINING` / `RAIN_LEVEL_CHANGE`。

### 3.2 群系降水类型

`Biome`（26.3）：

```java
public Biome.Precipitation getPrecipitationAt(BlockPos pos, int seaLevel) {
    if (!this.hasPrecipitation()) {
        return Biome.Precipitation.NONE;
    }
    return this.coldEnoughToSnow(pos, seaLevel)
        ? Biome.Precipitation.SNOW
        : Biome.Precipitation.RAIN;
}

public boolean shouldSnow(LevelReader level, BlockPos pos) {
    if (this.getPrecipitationAt(pos, level.getSeaLevel()) != Biome.Precipitation.SNOW) {
        return false;
    }
    if (level.isInsideBuildHeight(pos.getY())
        && level.getBrightness(LightLayer.BLOCK, pos) < 10) {
        BlockState state = level.getBlockState(pos);
        if ((state.isAir() || state.is(Blocks.SNOW))
            && Blocks.SNOW.defaultBlockState().canSurvive(level, pos)) {
            return true;
        }
    }
    return false;
}
```

关键点：

- 是否下雪只看 `getPrecipitationAt` 和方块光照，不看天空可见性；
- 下界群系 `has_precipitation=false`，所以原版返回 `NONE`；
- 只要让 `getPrecipitationAt` 始终返回 `SNOW`，服务端积雪和客户端雪粒子/雪柱都会按雪处理。

### 3.3 积雪逻辑

`ServerLevel.tickPrecipitation`（26.3）：

```java
BlockPos topPos = this.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos);
BlockPos belowPos = topPos.below();
Biome biome = this.getBiome(topPos).value();

if (this.isRaining()) {
    int maxHeight = this.getGameRules().get(GameRules.MAX_SNOW_ACCUMULATION_HEIGHT);
    if (maxHeight > 0 && biome.shouldSnow(this, topPos)) {
        BlockState state = this.getBlockState(topPos);
        if (state.is(Blocks.SNOW)) {
            int currentLayers = state.getValue(SnowLayerBlock.LAYERS);
            if (currentLayers < Math.min(maxHeight, 8)) {
                BlockState newState = state.setValue(SnowLayerBlock.LAYERS, currentLayers + 1);
                Block.pushEntitiesUp(state, newState, this, topPos);
                this.setBlockAndUpdate(topPos, newState);
            }
        } else {
            this.setBlockAndUpdate(topPos, Blocks.SNOW.defaultBlockState());
        }
    }
    // 下面还会处理结冰和炼药锅等
}
```

### 3.4 一个容易踩的坑：默认只堆 1 层

`GameRules`（26.3）：

```java
public static final GameRule<Integer> MAX_SNOW_ACCUMULATION_HEIGHT =
    registerInteger("max_snow_accumulation_height", GameRuleCategory.UPDATES, 1, 0, 8);
```

默认值是 **1**。也就是说，即使让全世界下雪，原版也只会在地面铺 1 层雪，永远不会到 8 层，更不会触发“满一格变细雪”。

**因此 mod 必须在服务器启动时把该 gamerule 设为 8。**

### 3.5 雪层与细雪

- `SnowLayerBlock.MAX_HEIGHT = 8`；
- 8 层雪的碰撞/视觉高度是一整格；
- `PowderSnowBlock` 是完整方块，实体进入会陷入并受冻；
- 原版 8 层雪不会自动变成细雪，需要 mod 额外转换；
- 细雪是全方块；按当前目标，细雪上方会继续生成雪层，雪层再次堆满 8 层后变成新的细雪，从而形成无限向上的“雪柱”。

### 3.6 客户端渲染

`ClientLevel.getPrecipitationAt` 直接使用 `Biome.getPrecipitationAt`；`WeatherEffectRenderer.extractRenderState` 使用：

- `level.getRainLevel(partialTicks)` 决定强度；
- `level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z)` 决定雪柱的上下范围；
- 每个 x/z 列用 `level.getPrecipitationAt` 判断是雨、雪还是无。

所以客户端只需要：

1. 让 `Biome.getPrecipitationAt` 返回 `SNOW`（这个 Mixin 双端生效）；
2. 让客户端收到 `rainLevel=1`（服务端在玩家进服/切换维度时发送）；
3. 下界因为高度图是基岩顶，需要特殊处理雪柱范围，否则雪会画在玩家头顶 100 格外的基岩顶上。

---

## 4. 目标行为定义

### 4.1 默认行为

- 主世界、下界、末地，以及自定义维度：**永远处于降雪状态**，不再出现晴天/雷雨切换。
- 所有群系（沙漠、恶地、海洋、下界荒地、末地等）：降雪类型为 `SNOW`。
- 所有群系基础温度默认设为低温（`-0.5`），让水面结冰、雪能落在冰面上，并与“全地图积雪”的观感一致。
- 雪在可支撑的方块表面持续累积，单个方块最多 8 层。
- 草、花、高草等方块不会被雪替换，雪会落在它们上方，不再阻挡积雪。
- 不可替换的花、台阶、栅栏等非流体方块表面也允许积雪。
- 已加载区块在全部维度中周期性补雪；区块刚加载时会按世界雪龄追平，因此新探索区域也有同步积雪。
- 第 7 层再加一层时，不生成第 8 层雪，而是**直接变成细雪方块**。
- 细雪上方继续降雪，雪层继续堆到 8 层后再变成细雪，允许**无限向上堆叠**。
- 下界的岩浆表面也允许积雪（通过 `SnowLayerBlock#canSurvive` 和防融化处理）。
- 可通过 `snowAccumulationSpeed` 调整降雪/堆积速度（默认 3 倍原版采样频率）。
- 关闭雷暴/闪电（默认），避免“雪天打雷”和雷击破坏。
- 保留原版 `maxSnowAccumulationHeight` 作为可配置项；mod 默认把它设为 8。

### 4.2 明确不做的内容

- 不直接修改群系 JSON 的温度字段，因此不会改变草/树叶颜色等视觉属性；
- 不新增“雪块”方块；
- 不改变细雪的物理/冷冻机制（使用原版 `PowderSnowBlock`）；
- 不限制雪柱高度；雪柱会一直向上生长，直到世界高度上限或没有可放置空间。

---

## 5. 实现方案

### 5.1 技术栈

| 项目 | 选择 |
|---|---|
| 游戏版本 | Minecraft 26.4 |
| 加载器 | Fabric Loader 0.20.1 |
| API | Fabric API 0.169.3+26.4 |
| 构建 | Gradle 9.8.2，Loom 1.19-SNAPSHOT |
| Java | JDK 25（26.4 要求） |
| 映射 | 26.x 自带官方名，无 Yarn/Mojang mappings 行 |
| 端 | 客户端 + 服务端双端 |
| 包名 | `dev.laffey.snowy`（可改） |
| Mod ID | `snowy` |

> 需要 JDK 25，例如 Temurin 25 或发行版提供的 JDK 25 包。

### 5.2 Mixin 清单

> 下面的 Java 片段是**示意代码**，省略了 Mixin 的 `@Shadow`/`((Level)(Object)this)` 样板；实际实现时会按目标类补齐。Mixin 目标方法名/描述符会用 `javap` 和 Mixin 日志逐项校验。

#### A. `LevelMixin`（common，服务端逻辑为主）

目标：让所有维度“有天气”，并让服务端始终认为在下雪。

```java
@Mixin(Level.class)
public abstract class LevelMixin {
    @Inject(method = "canHaveWeather", at = @At("HEAD"), cancellable = true)
    private void snowy$allowWeatherEverywhere(CallbackInfoReturnable<Boolean> cir) {
        if (SnowyConfig.enabled) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "getRainLevel", at = @At("HEAD"), cancellable = true)
    private void snowy$alwaysRainLevel(float partialTicks, CallbackInfoReturnable<Float> cir) {
        if (SnowyConfig.enabled && !this.isClientSide()) {
            cir.setReturnValue(1.0F);
        }
    }
}
```

说明：

- `canHaveWeather` 双端设为 true，这样客户端在收到 `rainLevel=1` 后 `isRaining()` 也为 true；
- `getRainLevel` 只在服务端强制 1，客户端仍使用服务器发来的真实 `rainLevel`，避免“客户端装 mod 后连原版服务器也永远下雪”；
- 不在客户端强制 `getRainLevel`，客户端渲染依赖服务端同步。

#### B. `ServerLevelMixin`

目标：停掉原版天气循环，固定雨量，控制降雪速度，并处理积雪/细雪。

```java
@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {
    @Inject(method = "advanceWeatherCycle", at = @At("HEAD"), cancellable = true)
    private void snowy$freezeWeather(CallbackInfo ci) {
        if (!SnowyConfig.get().enabled) return;
        ServerLevel level = (ServerLevel) (Object) this;
        level.setRainLevel(1.0F);
        if (SnowyConfig.get().disableThunder) level.setThunderLevel(0.0F);
        ci.cancel(); // 不再晴/雨/雷切换
    }

    // 原版 tickChunk 中 random.nextInt(48) 决定降雪采样概率；
    // snowAccumulationSpeed=3 时改成 nextInt(16)，约 3 倍采样频率。
    @ModifyConstant(method = "tickChunk",
        constant = @Constant(intValue = 48, ordinal = 0))
    private int snowy$snowAccumulationSpeed(int original) {
        if (!SnowyConfig.get().enabled) return original;
        int speed = Math.max(1, Math.min(48, SnowyConfig.get().snowAccumulationSpeed));
        return Math.max(1, original / speed);
    }
}
```

说明：

- `setRainLevel(1)` + `setThunderLevel(0)` 把字段固定住；
- `ci.cancel()` 防止原版在天气切换时向客户端发送 `RAIN_LEVEL_CHANGE=0` 把雪停掉；
- 玩家进服时 `PlayerList.sendLevelInfo` 会读取 `level.isRaining()` 和 `level.getRainLevel()`，由于 `canHaveWeather=true`、服务端 `getRainLevel=1`，会正确发送下雪状态；
- `snowAccumulationSpeed` 是整数倍率，范围 1–48，默认 3；它只改降雪采样频率，不影响方块随机 tick 速度。

#### C. `BiomeMixin`

目标：所有群系都返回雪，并把基础温度设为低温。

```java
@Mixin(Biome.class)
public abstract class BiomeMixin {
    @Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
    private void snowy$alwaysSnow(BlockPos pos, int seaLevel,
                                  CallbackInfoReturnable<Biome.Precipitation> cir) {
        if (SnowyConfig.get().enabled) {
            cir.setReturnValue(Biome.Precipitation.SNOW);
        }
    }

    @Inject(method = "getBaseTemperature", at = @At("HEAD"), cancellable = true)
    private void snowy$coldBiomes(CallbackInfoReturnable<Float> cir) {
        SnowyConfig.Data config = SnowyConfig.get();
        if (config.enabled && config.coldAllBiomes) {
            cir.setReturnValue(-0.5F);
        }
    }
}
```

说明：

- 必须绕过 `hasPrecipitation` 和温度判断，否则下界/末地/沙漠不会下雪；
- `Biome.getBaseTemperature` 返回 `-0.5F` 后，`Biome#getTemperature`、`shouldFreeze`、`warmEnoughToRain` 都会进入低温分支，水面会在暗处结冰，雪可以落在冰面上；
- `ignoreBlockLight` 默认开启，因此岩浆附近/照明处也能积雪；如果关闭，则保留 `blockLight < 10` 的原版限制，但会为岩浆表面及其上方雪柱做例外；
- 草/树叶颜色使用的是 `climateSettings.temperature` 字段，不是 `getBaseTemperature()`，所以不会被这个 Mixin 改掉；
- 这个 Mixin 双端生效：服务端 `shouldSnow` 通过，客户端 `ClientLevel.getPrecipitationAt` 返回雪；
- 副作用：炼药锅会接细雪而不是水，`isRainingAt` 不会把雪当雨（原版雪天本来也不触发雷击/淋湿）。

#### D. `ServerLevelMixin` 的积雪/细雪/无限堆叠处理

目标：7 层 → 8 层时换成细雪；细雪上方继续堆雪，形成无限雪柱；下界按玩家附近表面找雪面。

实现方式：直接在 `tickPrecipitation` 的 `HEAD` 注入并 `cancel()` 原版逻辑，复制必要步骤后做自定义处理。核心分支：

```java
BlockState state = level.getBlockState(topPos);
if (state.is(Blocks.SNOW)) {
    int layers = state.getValue(SnowLayerBlock.LAYERS);

    if (layers >= SnowLayerBlock.MAX_HEIGHT) {
        // 手动放置/命令生成的 8 层雪也直接转细雪
        if (config.convertFullSnow) {
            level.setBlockAndUpdate(topPos, Blocks.POWDER_SNOW.defaultBlockState());
        }
    } else if (layers < Math.min(maxHeight, SnowLayerBlock.MAX_HEIGHT)) {
        BlockState newState = state.setValue(SnowLayerBlock.LAYERS, layers + 1);
        Block.pushEntitiesUp(state, newState, level, topPos);

        if (config.convertFullSnow && layers + 1 >= SnowLayerBlock.MAX_HEIGHT) {
            level.setBlockAndUpdate(topPos, Blocks.POWDER_SNOW.defaultBlockState());
        } else {
            level.setBlockAndUpdate(topPos, newState);
        }
    }
} else {
    // 包括细雪上方的空气：继续放置新的雪层，允许无限向上堆
    level.setBlockAndUpdate(topPos, Blocks.SNOW.defaultBlockState());
}
```

说明：

- **不再检查目标位置下方是否有细雪**；细雪上方会继续生成雪层，雪层堆满后再变细雪；
- 原版 `MOTION_BLOCKING` 高度图不包含雪层，但包含细雪（完整方块），所以雪层会在同一格继续长到 8 层，细雪变高后高度图自然上移；
- 原版在 7→8 时先调用 `Block.pushEntitiesUp`，然后才 `setBlockAndUpdate`；我们保持这个顺序，替换为细雪；
- 需要处理“已经存在的 8 层雪”：自然降雪在 7→8 时转换；手动放置的 8 层雪由 `SnowLayerBlockMixin` 处理。

#### E. `SnowLayerBlockMixin`

目标：手动放置的 8 层雪也能变细雪；允许雪层放在下界岩浆上并防止被岩浆光照融化。

```java
@Mixin(SnowLayerBlock.class)
public abstract class SnowLayerBlockMixin {
    @Inject(method = "canSurvive", at = @At("HEAD"), cancellable = true)
    private void snowy$allowSnowOnLava(BlockState state, LevelReader level, BlockPos pos,
                                       CallbackInfoReturnable<Boolean> cir) {
        SnowyConfig.Data config = SnowyConfig.get();
        if (config.enabled && config.snowOnLava
            && level.getFluidState(pos.below()).is(FluidTags.LAVA)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "randomTick", at = @At("HEAD"), cancellable = true)
    private void snowy$convertFullLayer(BlockState state, ServerLevel level, BlockPos pos,
                                         RandomSource random, CallbackInfo ci) {
        SnowyConfig.Data config = SnowyConfig.get();
        if (!config.enabled) return;

        int layers = state.getValue(SnowLayerBlock.LAYERS);
        if (config.convertFullSnow && layers >= SnowLayerBlock.MAX_HEIGHT) {
            level.setBlockAndUpdate(pos, Blocks.POWDER_SNOW.defaultBlockState());
            ci.cancel();
            return;
        }

        // 岩浆光照为 15，原版 randomTick 会立刻融雪；放行岩浆上的雪层。
        if (config.snowOnLava
            && level.getFluidState(pos.below()).is(FluidTags.LAVA)) {
            ci.cancel();
        }
    }
}
```

说明：

- `canSurvive` 只对“下方是岩浆”的情况返回 true；其他方块仍走原版支撑检查；
- `randomTick` 中，8 层雪优先转细雪；未满 8 层且位于岩浆上时取消原版融化；
- 允许雪在岩浆表面堆积是刻意行为，视觉上雪层会浮在岩浆上方。

#### F. 下界积雪位置（关键）

原版 `tickPrecipitation` 用 `MOTION_BLOCKING` 高度图。下界高度图顶部是基岩顶，雪会堆在玩家头顶/基岩顶，实际看不到。

方案：在自定义的 `tickPrecipitation` 里，对 `dimensionType().hasCeiling()` 的维度改为“玩家附近表面 + 现有雪柱顶部”。

伪代码：

```java
private BlockPos snowy$findTop(ServerLevel level, BlockPos pos, SnowyConfig.Data config) {
    BlockPos original = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos);
    if (!config.snowInCeilingDimensions || !level.dimensionType().hasCeiling()) {
        return original;
    }

    Player player = level.getNearestPlayer(
        pos.getX(), pos.getY(), pos.getZ(),
        config.ceilingSearchRadius, false
    );
    if (player == null) {
        return original;
    }

    int startY = Math.min(player.blockPosition().getY() + 8, level.getMaxY() - 1);
    for (int y = startY; y >= level.getMinY(); y--) {
        BlockPos candidate = pos.atY(y);
        BlockState state = level.getBlockState(candidate);

        // 部分雪层：直接作为目标，下一层会 +1
        if (state.is(Blocks.SNOW)
            && state.getValue(SnowLayerBlock.LAYERS) < SnowLayerBlock.MAX_HEIGHT) {
            return candidate;
        }
        // 细雪/8 层雪：向上爬到雪柱顶部，继续堆
        if (state.is(Blocks.POWDER_SNOW) || state.is(Blocks.SNOW)) {
            return snowy$climbSnowColumn(level, candidate);
        }
        // 空气 + 下方可支撑（包含岩浆，见 SnowLayerBlockMixin）
        if (state.isAir()
            && Blocks.SNOW.defaultBlockState().canSurvive(level, candidate)) {
            return candidate;
        }
    }
    return original;
}

private BlockPos snowy$climbSnowColumn(ServerLevel level, BlockPos from) {
    BlockPos top = from;
    while (top.getY() < level.getMaxY() - 1) {
        BlockState above = level.getBlockState(top.above());
        boolean fullSnow = above.is(Blocks.SNOW)
            && above.getValue(SnowLayerBlock.LAYERS) >= SnowLayerBlock.MAX_HEIGHT;
        if (above.is(Blocks.POWDER_SNOW) || fullSnow) {
            top = top.above();
        } else {
            break;
        }
    }
    return top.above();
}
```

行为：

- 只在下界这类“有天花板”的维度启用；
- 以玩家 Y 为锚点向下找最近表面；遇到现有雪层/细雪时爬到顶部，继续向上堆；
- 玩家在洞穴、岩浆海上方、桥上，都能在附近表面落雪；
- 岩浆上的空气 + `SnowLayerBlock#canSurvive` 覆盖（见 E）使雪可以落在岩浆上；
- 没有玩家在附近时退回原版高度图（雪在基岩顶，不影响玩家）；
- 搜索深度有限（玩家 Y+8 到 minY），每次只在降雪采样时执行，性能可控。

实现要点：

- 不再用 `@ModifyExpressionValue`，而是完整接管 `tickPrecipitation`，避免高度图调用 owner 和描述符问题；
- `getNearestPlayer` 使用 `EntityGetter` 默认方法；
- 搜索/攀爬只做有限次方块查询。

#### G. 客户端下界雪柱

原版 `WeatherEffectRenderer` 用 `level.getHeight(MOTION_BLOCKING, x, z)` 作为雪柱顶部；下界返回基岩顶，雪柱会画在玩家头顶很远的地方。

客户端 Mixin：

```java
@Mixin(WeatherEffectRenderer.class)
public abstract class WeatherEffectRendererMixin {
    @ModifyExpressionValue(
        method = "extractRenderState",
        at = @At(value = "INVOKE",
                 target = "Lnet/minecraft/client/multiplayer/ClientLevel;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I")
    )
    private int snowy$renderInCeilingDimensions(int original,
                                                 @Local(argsOnly = true) ClientLevel level,
                                                 @Local(argsOnly = true) Vec3 cameraPos) {
        SnowyConfig.Data config = SnowyConfig.get();
        if (config.enabled && config.snowInCeilingDimensions
            && level.dimensionType().hasCeiling()) {
            return Mth.floor(cameraPos.y);
        }
        return original;
    }
}
```

效果：

- 下界雪柱以摄像机为中心，在 `cameraY ± weatherRadius` 范围内渲染；
- 玩家能看到“雪从头顶落下”，虽然物理上穿过了基岩顶；
- 主世界/末地保持原版高度图行为；
- 如果渲染 API 在 26.4 改动，可退化为客户端 `ClientTickEvents` 在玩家周围生成 `ParticleTypes.SNOWFLAKE`，只对下界启用。

#### H. 把 `maxSnowAccumulationHeight` 设为 8

```java
ServerLifecycleEvents.SERVER_STARTED.register(server -> {
    SnowyConfig.Data config = SnowyConfig.get();
    if (config.enabled && config.forceMaxSnowHeight) {
        server.getGameRules().set(
            GameRules.MAX_SNOW_ACCUMULATION_HEIGHT,
            8,
            server
        );
    }
});
```

- 只在服务器启动时设置一次；
- 如果玩家之后手动改 gamerule，mod 不覆盖（重启后重新设为 8）；
- 如果配置关闭，完全交给玩家控制。

---

## 6. 配置项（建议默认值）

`config/snowy.json`：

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

说明：

- `enabled`：总开关；关闭时所有 Mixin 走原版；
- `convertFullSnow`：8 层雪 → 细雪；
- `forceMaxSnowHeight`：启动时把 `maxSnowAccumulationHeight` 设为 8；
- `snowInCeilingDimensions`：下界等有天花板维度在玩家附近积雪；
- `renderSnowInCeilingDimensions`：下界客户端渲染雪柱；
- `coldAllBiomes`：把所有群系基础温度设为 `-0.5F`，让水面结冰、雪与低温环境一致；
- `snowOnLava`：允许雪层放在岩浆表面，并防止岩浆光照导致立即融化；
- `ignoreBlockLight`：忽略方块光照限制，保证岩浆附近、雪柱上方和照明区域也能持续积雪；默认开启；
- `snowAllSurfaces`：允许所有非流体方块表面（含不可替换的花、台阶、栅栏）积雪；
- `globalSnow`：可选的额外周期补雪，默认关闭；开启后每列每次只加 1 层；
- `seedLoadedChunks`：区块加载时按世界雪龄补雪；
- `globalCatchUp`：使用持久化全球雪龄为新区块做 Poisson 分布采样；雪龄每 tick 按当前随机刻速度累加，改变速度不会重算历史；
- `globalCatchUpMaxLayers`：全球追平上限，默认 0（不限制，只受世界高度限制）；设为 8 可限制为一格细雪；
- `globalSnowIntervalTicks`：全局补雪间隔，默认 20 tick；
- `globalSnowColumnsPerChunk`：可选周期补雪每个已加载区块每次处理的列数，默认 2；
- `seedChunksPerTick`：每 tick 处理的区块加载补雪数量，默认 1；
- `snowAccumulationSpeed`：降雪采样倍率，1–48，默认 3；
- `ceilingSearchRadius`：下界找玩家的半径；
- `disableThunder`：固定雷暴等级为 0。

可选扩展（不在第一版）：

- `powderSnowHazard`：细雪是否造成冷冻伤害（原版默认会）；
- `maxSnowColumnHeight`：限制雪柱最大高度（当前目标为无限堆叠，默认不限制）。

---

## 7. 项目结构

```
snowy/
├── build.gradle
├── settings.gradle
├── gradle.properties
├── gradlew
├── gradle/wrapper/
├── PLAN.md
├── README.md
├── .gitignore
└── src/
    ├── main/
    │   ├── java/dev/laffey/snowy/
    │   │   ├── Snowy.java                 # ModInitializer
    │   │   ├── SnowyConfig.java           # JSON 配置
    │   │   ├── SnowySnowAge.java          # 持久化全球雪龄
    │   │   ├── SnowySnowClock.java        # 雪龄累加 / 目标层数
    │   │   ├── SnowyPlacement.java        # 表面查找 / 积雪
    │   │   ├── SnowyGlobalSnow.java       # 加载补雪 / 周期补雪
    │   │   ├── SnowyServer.java           # gamerule / 生命周期
    │   │   └── mixin/
    │   │       ├── LevelMixin.java
    │   │       ├── ServerLevelMixin.java
    │   │       ├── BiomeMixin.java
    │   │       └── SnowLayerBlockMixin.java
    │   └── resources/
    │       ├── fabric.mod.json
    │       ├── snowy.mixins.json
    │       └── assets/snowy/icon.png      # 可选
    └── client/
        ├── java/dev/laffey/snowy/client/
        │   ├── SnowyClient.java
        │   └── mixin/WeatherEffectRendererMixin.java
        └── resources/
            └── snowy.client.mixins.json
```

Fabric 26.3 示例工程使用 `splitEnvironmentSourceSets()`，`src/main` 为 common，`src/client` 为客户端专用；客户端 Mixin 配置通过 `fabric.mod.json` 的 `environment: client` 挂载。

---

## 8. 实施步骤

### 阶段 0：环境准备

1. 安装 JDK 25（例如 Temurin 25 或发行版提供的 JDK 25 包）。
2. 使用 Fabric 官方 `fabric-example-mod` 的 `26.3` 分支作为骨架：
   - Loader `0.20.1`；
   - Fabric API `0.169.x+26.3`；
   - Loom `1.19-SNAPSHOT`；
   - Gradle wrapper `9.8.2`；
   - Java release 25。
3. 修改 `gradle.properties`、`settings.gradle`、`fabric.mod.json` 为 `snowy`。
4. 先跑一次 `./gradlew build`，确认空工程能编译、JDK 25 工具链正常。

### 阶段 1：基础 mixin

1. `LevelMixin`：`canHaveWeather`、服务端 `getRainLevel`；
2. `ServerLevelMixin`：`advanceWeatherCycle` 固定天气；
3. `BiomeMixin`：`getPrecipitationAt` 返回 `SNOW`；
4. `ServerLifecycleEvents.SERVER_STARTED` 设置 gamerule 8；
5. 启动开发客户端，确认主世界所有群系开始下雪、雪层能到 8 层。

### 阶段 2：细雪转换与无限堆叠

1. 在 `tickPrecipitation` 中接管积雪逻辑；
2. 7→8 时替换为 `POWDER_SNOW`；
3. 细雪上方继续生成雪层，允许无限向上堆叠；
4. 加 `SnowLayerBlockMixin` 处理手动 8 层雪；
5. 加 `getBaseTemperature` 低温 Mixin 和岩浆积雪支持；
6. 测试：沙漠、雪原、下界、末地都能形成细雪，且细雪上能继续长高。

### 阶段 3：下界/末地覆盖

1. `ServerLevelMixin` 中按玩家 Y 找下界表面，并沿现有雪柱爬到顶部；
2. 客户端 `WeatherEffectRenderer` 下界雪柱改为摄像机 Y；
3. 末地直接走原版高度图（无天花板，预期正常）；
4. 测试：下界洞穴、岩浆海上方、基岩顶、末地岛屿。

### 阶段 4：配置、兼容、打包

1. JSON 配置加载/默认生成（含速度、低温、岩浆选项）；
2. 可选 `/snowy reload` 命令；
3. 测试与 Sodium/Iris、Lithium、Serene Seasons 等常见 mod 的兼容；
4. `./gradlew build` 产出 jar；
5. 写 README（安装、配置、已知限制）。

---

## 9. 测试计划

### 9.1 构建

```bash
./gradlew build
./gradlew runClient
./gradlew runServer
```

### 9.2 游戏内场景

| 场景 | 预期 |
|---|---|
| 沙漠白天 | 地面/沙子上持续下雪，积雪到 8 层变细雪 |
| 雪原 | 与原版雪原类似，但更快堆满并转细雪 |
| 热带海洋 | 水面在暗处结冰，冰面上可积雪 |
| 下界荒地 | 玩家附近地面/洞穴表面降雪；岩浆表面也能积雪；基岩顶不影响玩家 |
| 末地中央岛 | 末地石表面降雪并转细雪 |
| 细雪上方 | 继续生成雪层，雪层到 8 层后再变细雪，雪柱持续长高 |
| 手动 `snow[layers=7]` | 下一轮降雪变细雪 |
| 手动 `snow[layers=8]` | 随机 tick 后变细雪 |
| `snowAccumulationSpeed=1/3/10` | 降雪速度明显不同 |
| 下界岩浆表面 | 雪层可以放在岩浆上方，且不会立刻融化 |
| `/gamerule max_snow_accumulation_height 0` | 不再积雪（尊重 gamerule） |
| 关闭配置 `enabled` | 恢复原版天气/积雪 |
| 原版客户端连 mod 服务器 | 方块变化可见，但暖群系看到的是雨/无雪（已知限制） |

### 9.3 快速测试命令

```mcfunction
/gamerule random_tick_speed 1000
/gamerule max_snow_accumulation_height 8
/setblock ~ ~ ~ snow[layers=7]
/execute in minecraft:the_nether run tp @s 0 64 0
/execute in minecraft:the_end run tp @s 0 80 0
```

测试完成后把 `random_tick_speed` 调回 3。

### 9.4 性能

- 默认降雪采样频率是每 chunk 每 tick 约 `tickSpeed/48`（默认 3/48 = 1/16），和原版一致；
- 我们的下界表面搜索只在降雪采样时执行，深度有限；
- 用 `spark` 或服务端 tick 时间观察在 `randomTickSpeed=1000` 下的最坏情况；
- 若出现卡顿，优先降低 `randomTickSpeed` 或关闭 `snowInCeilingDimensions`。

---

## 10. 风险与已知限制

1. **26.3 较新**：Fabric Loom 1.19-SNAPSHOT、Gradle 9.8.2、Java 25 都是新工具链；锁定版本，构建失败时退到 1.21.11。
2. **细雪很危险**：细雪会让实体陷入并冷冻；全地图细雪会显著改变生存难度。提供 `convertFullSnow` 开关，测试前备份世界。
3. **无限雪柱会改变地形**：雪柱会持续向上生长，可能遮挡视线、覆盖建筑、增加方块更新和存档体积；`snowAccumulationSpeed` 越高越明显。
4. **低温会改变水体行为**：`coldAllBiomes=true` 后所有水面在暗处会结冰，海洋/河流会逐渐冰封；如果不想改变水体，可把该选项设为 false。
5. **下界是人工降雪**：原版下界没有天空，雪柱会穿过基岩顶/天花板；这是为了满足“所有维度”而做的视觉妥协。
6. **岩浆积雪是刻意行为**：雪层/细雪会浮在岩浆表面，不符合原版物理；由 `snowOnLava` 控制。
7. **客户端 mod 必需**：暖群系/下界/末地的雪柱依赖客户端 `Biome` Mixin 和天气渲染；原版客户端只能看到方块变化，看不到雪。
8. **Mixin 冲突**：Serene Seasons、Ecliptic Seasons 等改天气/群系的 mod 可能冲突；用 `@Inject` 而非 `@Overwrite`，并在 README 标注。
9. **群系降水全局副作用**：炼药锅会接细雪，`isRainingAt` 不再视为雨；与“雪天”语义一致，但属于行为变化。
10. **未加载区块不能实时模拟**：Minecraft 不会 tick 未加载区块。本 mod 在区块加载时按世界雪龄追平，并对所有已加载区块周期补雪；完全离线的区块不会被实时修改，这是不强制加载全地图前提下的上限。
11. **区块加载补雪有成本**：每个区块会对 16×16 列做一次表面扫描；默认 `seedChunksPerTick=1`，大量区块同时加载时仍可能出现短暂卡顿。

---

## 11. 备选方案

### 11.1 Minecraft 1.21.11

如果不想装 JDK 25，可改目标 1.21.11：

- Java 21；
- Fabric Loader 0.19.x，Fabric API 0.141.x+1.21.11；
- Yarn 映射，Mixin 目标名需要按 Yarn 调整；
- 1.21.11 的积雪逻辑可能在 `ServerLevel.tickChunk` 内，需重新核对 hook 点；
- 功能设计不变。

### 11.2 仅数据包

不推荐：能改群系降水和温度，但无法覆盖下界/末地天气，也无法做 8 层→细雪转换。

### 11.3 NeoForge

可行，但 Fabric + Mixin 更轻量；如果目标整合包是 NeoForge，再迁移。

---

## 12. 已确认的决策

1. **目标版本**：Minecraft 26.4 + Fabric + Java 25。
2. **下界行为**：玩家附近表面降雪 + 客户端雪柱穿顶；岩浆表面允许积雪。
3. **客户端要求**：双端安装；原版客户端只能看到方块变化。
4. **细雪与堆叠**：不阻止细雪上继续堆雪，允许无限向上堆叠；保留原版细雪冷冻伤害。
5. **群系温度**：所有群系基础温度设为低温，水面结冰，雪可落在冰面。
6. **堆积速度**：通过 `snowAccumulationSpeed`（默认 3，范围 1–48）可调。

---

## 14. 参考来源（调研时使用）

- Fabric 官方示例 mod `26.3` 分支：<https://github.com/FabricMC/fabric-example-mod/tree/26.3>
- Fabric 版本元数据：<https://meta.fabricmc.net/>
- Minecraft 26.3 源码参考（非官方镜像；落地前会用官方 server/client jar + `javap` 复核 Mixin 目标描述符）：<https://mc-packet-reference.netlify.app/26.x/source/net/minecraft/server/level/ServerLevel>
- Minecraft 版本清单：<https://piston-meta.mojang.com/mc/game/version_manifest_v2.json>
- 26.3 `PlayerList.sendLevelInfo` 天气同步逻辑、`Level.canHaveWeather`、`Biome.getPrecipitationAt`、`ServerLevel.tickPrecipitation`、`GameRules.MAX_SNOW_ACCUMULATION_HEIGHT` 默认值等，均以 26.3 源码为准。
