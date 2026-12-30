# mcmods_exporter

这是一个为百科网站批量建档准备数据的客户端 Mod。它在游戏内把运行时对象整理为稳定、精简的数据结构，并把当前生效资源和真实客户端渲染结果打包成 ZIP，避免上传后再反编译 Mod、猜测资源覆盖关系或重复做格式转换。

当前构建支持 Minecraft 1.21.4、Java 21、Fabric 与 NeoForge。两端都需要 Architectury API 15.0.3。NeoForge 使用 JEI 20.0.0.4。Fabric 需要 Fabric API，如需查看器导出请安装 REI 18.0.815 及其依赖。[构建版本](gradle.properties) · [构建与验证方法](docs/contract-validation.md)

## 已实现的内容

| 类别 | 输出 |
| --- | --- |
| 物品、工具、装备、方块 | 注册 ID、多语言名称、堆叠/耐久/类型/等级/速度/攻击/装备/食物/附魔兼容属性、方块硬度/抗爆/挖掘要求，以及 32/128/256 PNG |
| 方块模型贴图 | 从注册物品/方块出发递归导出生效 blockstate、父/子模型、composite、OBJ/MTL 和实际引用贴图；不复制未引用整目录 |
| 方块实体模型 | 箱子、末影箱及其他 BlockEntityRenderer 的静态 OBJ、逐四边形六面 UV JSON、原始实体贴图；箱子包含单箱和双箱左右变体 |
| 进度/成就网 | 从单人服务器完整列表（远程服回退客户端同步列表）导出根节点、父子关系、显示坐标、条件、要求组、奖励、图标，并按每种已发现语言输出标题和描述 |
| 标签 | 每个运行时注册表的 tag ID 及游戏已经解析完成的最终成员列表 |
| 状态效果 | 效果 ID、分类、颜色、即时/有益属性、多语言名称，以及效果自身的 32/128/256 透明 PNG；不导出药水瓶和药箭 |
| 流体与化学品 | 流体本体 ID、名称和实际流体贴图；Mekanism 10.7 统一化学品栈标记为 `chemical_family=mekanism`，保留可用的数量、Tag、多语言名称和图标，旧版四种独立栈仍分开识别 |
| 配方 | 游戏已解析后的规范化输入候选、输出、类型和可用的序列化器 ID |
| 配方 GUI | 一个 JEI 类别可有多个布局模板，每个模板对应一张无物品背景。类别记录 Catalyst，配方绑定记录槽位与候选材料，也可记录可公开取得的能量、时间和温度 |
| 生物实体 | 注册信息、默认属性/掉落/刷怪蛋/繁殖材料、群系刷怪规则、透明斜视角 32/128/256 PNG、静态 idle OBJ、UV、法线、纹理引用 |
| 附魔 | 类型、稀有度、等级、类别、宝藏/诅咒/交易/发现属性和多语言名称 |
| 热键 | 只保留目标 Mod 的翻译键、类别、默认绑定、当前绑定、是否解绑和多语言名称 |
| 标签页、机器与交易 | 创造模式标签页成员、方块—方块实体—菜单标题关系、MenuType ID、村民/流浪商人交易的明确标记运行时样本 |
| 世界生成数据 | Mod 新增的维度、维度类型、生物群系、配置/放置地物、顶层结构、结构集的放置参数、噪声，以及 Forge/NeoForge 生物群系与结构 Modifier 等动态注册表和生效数据定义 |
| 结构与战利品表 | 顶层结构定义、结构集引用及省略的内部模板总数；按方块、宝箱、生物、钓鱼等分类的战利品表、谓词、物品修饰器、递归依赖和静态候选产物 |
| Mod 元数据 | Mod ID、版本、作者、许可证、主页、源码和问题链接 |

## 安装和手动导出

1. 将 Minecraft 1.21.4 对应加载器的导出器、Architectury API 和上述依赖放入实例的 `mods/`。
2. 加载目标 Mod 及需要采集的资源包和数据包。如需其翻译，再启用 i18n 自动汉化更新 Mod。
3. 进入一个单人世界或服务器，等待配方、进度与标签同步完成。
4. 执行命令：

```text
/mcmods_export examplemod all
/mcmods_export examplemod data
/mcmods_export examplemod images
/mcmods_export all all
/mcmods_export status
/mcmods_export cancel
```

默认输出到游戏目录的 `mcmods-export/`，最终文件名为 `<导出的Mod ID>-<yyyyMMdd-HHmmss-SSS>.zip`。多个 ID 使用 `+` 连接，例如 `create+mekanism-20260710-153012-123.zip`。ZIP 校验并发布后，导出器清理隐藏暂存目录。输出目录所在文件系统须支持同目录硬链接。命名空间支持命令补全。`all` 会导出所有命名空间（导出器自身除外），文件名前缀为 `all-mods`。网站单项目资料导入请使用 `/mcmods_export <目标MODID> all`。全量包供离线采集。[网站单项目导入范围](docs/export-format-v1.md#网站单项目导入范围)

## 启动参数自动导出

以下均为 JVM 参数，应填在启动器的“额外 JVM 参数”中：

```text
-Dmcmods.export.auto=true
-Dmcmods.export.namespaces=examplemod,anothermod
-Dmcmods.export.output=mcmods-export
-Dmcmods.export.languages=zh_cn,en_us,ja_jp
-Dmcmods.export.profile=all
-Dmcmods.export.modules=all
-Dmcmods.export.sizes=32,128,256
-Dmcmods.export.tickBudgetMs=12
-Dmcmods.export.exit=true
-Dmcmods.export.recipeTypes.exclude=create:automatic_shaped
-Dmcmods.export.recipeTypes.templateOnly=minecraft:anvil
```

参数说明：

- `auto`：进入世界并建立连接后等待 40 个客户端 tick；选择 JEI 模块时还会等待已安装的查看器就绪。任务创建失败会按 40 tick 起步的退避重试，最长间隔 1 分钟（按 20 TPS 计算）。任务一旦被接受，后续打包失败或取消保留暂存目录，修复后可手动重试。遇到特殊服务器同步延迟时，可在需要的配方和标签可见后手动导出。
- `namespaces`：逗号分隔；留空或 `all` 表示全部。
- `output`：相对路径以游戏目录为基准，也可用绝对路径。
- `languages`：额外要求输出的语言；导出器还会自动发现目标 Mod 当前资源栈内的全部 `lang/*.json`，`en_us` 总会作为回退语言加入。
- `recipeTypes.exclude`：完全排除指定的 `recipe_type_id`。
- `recipeTypes.templateOnly`：保留类别、Catalyst、背景 GUI 与模板，但不导出具体配方；适合铁砧等动态条目很多的类别。

- `profile`：`data`、`images` 或 `all`。
- `modules`：逗号分隔的模块 ID；留空或 `all` 表示启用当前 profile 允许的全部模块。可选值为 `compatibility`、`registries`、`associations`、`trades`、`tags`、`recipes`、`advancements`、`worldgen`、`resources`、`block_entity_models`、`entity_models`、`item_icons`、`block_icons`、`effect_icons`、`jei`、`entity_renders`。语言模块始终启用，保证名称引用可解析。
- `sizes`：会保留用户增加的尺寸，同时始终包含需求规定的 32、128、256。
- `tickBudgetMs`：每个客户端 tick 的软时间预算，范围 1–100 ms。调度器在两步之间检查时间。注册表逐对象采集并分步写入各行，世界生成注册表逐条编码，语言阶段逐语言处理。资源逐文件查找、复制和追踪依赖，索引逐条组装。单次资源调用、其它阶段整份 JSON 写入及渲染仍可能超过预算。最终压缩、CRC 校验与暂存清理在后台执行。[1.20.1 历史对照与测量口径](docs/contract-validation.md#resource-scheduling-comparison)
- `exit`：仅自动模式生效，ZIP 成功生成后关闭客户端；打包失败时保留客户端与暂存目录，便于排查。

首次运行会生成 `config/mcmods_exporter.properties`，可填写同名配置键。JVM `-D` 参数优先于配置文件。[配置文件与配方过滤规则](docs/recipe-type-export-policy.md)

若要做到完全无人值守，可再使用 Minecraft 1.21.4 的游戏参数：

```text
--quickPlaySingleplayer ExportWorld
```

它会打开名为 `ExportWorld` 的测试世界，导出器随后自动工作并按 `mcmods.export.exit` 退出。渲染依赖 OpenGL，因此不能在纯服务端或没有图形上下文的 headless 环境运行。

## i18n 自动汉化更新兼容方式

语言导出不是只读取 Mod jar 中的静态文件，而是扫描目标命名空间当前资源栈内的全部 `lang/*.json`，再按照 Minecraft 的低到高优先级逐层合并每种语言。因此 Mod 自带的中文、英语、俄语等语言会全部自动输出，i18n Mod 下载并加载的汉化资源包也会覆盖原始翻译。每个注册对象同时带有：

```json
{
  "id": "examplemod:copper_machine",
  "translation_key": "block.examplemod.copper_machine",
  "names": {
    "zh_cn": "铜制机器",
    "en_us": "Copper Machine"
  }
}
```

`translations/<locale>.json` 只保存网站实际需要的最终翻译映射，不保留资源包内部信息。

## ZIP 内目录

```text
manifest.json
registries/*.json
translations/<locale>.json
tags/tags.json
ingredients/ingredients.json
ingredients/<ingredient type>/<size>/<namespace>/<id>--<hash>.png
recipes/recipes.json
recipes/jei/categories.json
recipes/jei/backgrounds/<category namespace>/<category>/<template_id>.png
recipes/jei/templates/<category namespace>/<category>.json
recipes/jei/recipes/<category namespace>/<category>.json
advancements/advancements.json
advancements/localized/<locale>.json
worldgen/registries.json
worldgen/dimensions.json
worldgen/biomes.json
worldgen/entity_spawns.json
worldgen/natural_generation.json
worldgen/structures.json
worldgen/loot_tables.json
worldgen/data_files.json
data/<namespace>/dimension/...
data/<namespace>/dimension_type/...
data/<namespace>/worldgen/...
data/<namespace>/loot_table/...
data/<namespace>/predicate/...
data/<namespace>/item_modifier/...
data/<namespace>/forge|neoforge/biome_modifier/...
data/<namespace>/forge|neoforge/structure_modifier/...
icons/items/<size>/<namespace>/<id>.png
icons/blocks/<size>/<namespace>/<id>.png
icons/mob_effects/<size>/<namespace>/<id>.png
entities/renders/<size>/<namespace>/<id>.png
entities/models/<namespace>/<id>.obj
entities/models/<namespace>/<id>.json
block_entities/index.json
block_entities/models/<namespace>/<block id>/<variant>.obj
block_entities/models/<namespace>/<block id>/<variant>.mesh.json
assets/<namespace>/blockstates/...
assets/<namespace>/models/...
assets/<namespace>/textures/...
resources/index.json
compatibility/capabilities.json
```

索引 JSON 使用 UTF-8，依各自的 `schema_version` 解析。翻译映射与复制的游戏资源保持其原始文档约定。`manifest.json` 记录各阶段计数和错误样本。每个已执行阶段记录 `work_steps` 和 `max_step_us`（最长一次调度的微秒数，含本阶段初始化）。在 ZIP 发布前，切换世界或连接、可见的资源重载、服务端数据栈更换和客户端正常关闭均会取消任务。打包失败时，暂存目录在可写的情况下记录 `status=failed`。进程被强制终止后，待确认的隐藏文件与暂存目录可能需要人工清理。[包格式](docs/export-format-v1.md)

清单的错误样本只包含阶段、逻辑对象和异常类型。详细异常样本保存在游戏目录的私有 `logs/mcmods-export-*.log`，游戏日志会提示文件名。单个对象失败可形成包含错误的已结束包。验收需同时检查 `status`、每个阶段、`error_count` 与 `compatibility/capabilities.json`。模板省略、能力降级和执行失败各有独立标记。[诊断与复跑](docs/contract-validation.md#producing-a-package-from-a-checkout)

## 实体模型边界

OBJ 是实体在 idle 姿态下的基础 `EntityModel` 静态快照，含顶点、四边形、UV 和法线。代码动画、骨骼约束、装备、发光层、粒子与第三方自定义渲染管线无法无损放进 OBJ，因此：

- PNG 使用实体真实 renderer，包含能正常绘制的渲染层；
- JSON 记录网站渲染需要的模型能力和纹理引用，不保存实现类名；
- OBJ 明确标记 `base_model_only=true`，不会假装是可编辑的完整动画工程；
- 无法实例化或不是 `LivingEntity` 的对象会记入 manifest 的跳过/错误统计。

## 配方 GUI 策略

单人世界下，`recipes/recipes.json` 使用服务端完整配方表。联机时基础配方只包含能获取真实 ID 的配方，未筛选命名空间的导出还会在 `client_displays` 中保留已解锁的展示。数字展示索引仅在当前连接内有效。

`jei_recipe_gui` 阶段在 NeoForge 使用 JEI 公共 API 读取类别、隐藏配方和工作站。在 Fabric 上，REI 适配器从显示注册表和实际槽位组件取得布局、材料与工作站。它不会补造 JEI 专属配方，因此将布局能力标记为 `degraded`。没有 REI 时标记为 `unavailable`。下列字段沿用 v0.10.2 协议。

- `recipe_type_id`：合成方式/类别 ID，例如某台机器的合成类别；它可以对应多个模板，每个 `template_id` 独占一张背景 PNG；
- `recipe_id`：某一条具体配方 ID；优先读取 JEI 类别注册名，其次读取原版 Recipe ID，仍不存在时生成本次导出内唯一 ID，因此每个布局都有该字段；
- `recipe_id_source` 和 `recipe_id_canonical`：区分原版 ID、JEI 类别权威 ID和只适合本次包内关联的合成 ID。

`recipes/jei/categories.json` 会按 `recipe_type_id` 导出 JEI 正式注册的 `catalysts`，即使用该类别的工作台、熔炉或模组机器方块；一个类别可以对应多个机器。没有注册 Catalyst 时输出空数组，不根据标题或背景猜测。

每个模板背景取第一次产生该 `template_id` 的配方创建查看器布局，清空 JEI 显示覆盖或 REI 槽位材料后单独渲染。第三方类别自行绘制的内容需在实际客户端检查。不同模板即使图片相同也使用不同 PNG。模板只保存完整可容纳槽位的稳定 `slot_id`、角色、`rect` 与 `visual_rect`，具体配方只保存 `template_id` 及 `slot_id → alternatives`；未使用槽位以 `minecraft:air` 明确占位但不计入输入。工作台木棍、木门等配方共享完整 3×3 模板，机械动力合成器等动态容量类别则生成多个模板和对应背景。完整格式见 [`docs/jei-template-export-v1.md`](docs/jei-template-export-v1.md)。

历史包缺少 `ordered` 字段时，可先按[存量排序字段诊断与处置说明](docs/legacy-jei-ordering.md)只读统计。缺失不能推断为 `false`；保留原包，具备原始环境时使用修正版重新导出并通过正常审核形成新修订。

## 构建与验证

```powershell
$env:JAVA_HOME='C:\path\to\jdk-21'
.\gradlew.bat --no-daemon clean :common:test :fabric:build :neoforge:build
```

产物：

- `fabric/build/libs/mcmods_exporter-0.10.2.jar`
- `neoforge/build/libs/mcmods_exporter-0.10.2.jar`

实际版本号取自根目录 `gradle.properties` 的 `mod_version`。安装对应加载器的 remapped JAR。Linux 和 macOS 使用 `./gradlew` 传入相同参数。[协议校验、产物哈希与真实原包验证](docs/contract-validation.md)

## 后续版本适配

导出包供网站前端预检、上传，再由后端导入和审核；客户端仅将文件写入游戏机本地。

`common` 实现配置、任务调度、错误隔离、OBJ 写入和各导出阶段，包格式定义在 `schema/`。Fabric 与 NeoForge 的客户端入口注册导出命令，在每个客户端 tick 结束时调用 `ExportBootstrap.tick`，关闭时调用 `ExportCoordinator.clientStopping` 等待本次文件收尾。升级 Minecraft 时优先核对下列 API 边界。

- `render/OffscreenRenderer.java`：RenderTarget、GuiGraphics、投影矩阵；
- `stage/JeiRecipeGuiStage.java`：JEI 类别空白背景与配方槽位 API；
- `stage/RecipeDataStage.java`、`AdvancementStage.java`：新版 RecipeHolder/AdvancementHolder；
- `stage/WorldgenDataStage.java`：动态注册表、服务端数据资源栈和顶层结构定义与内部模板跳过规则；
- `stage/RegistryDataStage.java`：数据驱动附魔和新版组件系统；
- Fabric/NeoForge 子模块的事件和元数据。

导出 Schema 采用独立版本号，不跟随 Minecraft 版本；网站导入器无需因为 Minecraft 升级而同步重写。详细清单见 [docs/version-porting.md](docs/version-porting.md)。

## 参考项目与许可证说明

架构和技术调研参考了 RecipeRenderer、IconExporter、resoureexporter 和 WikiZoomer。此工程为独立实现，没有复制无许可证项目的源码；参考项目的许可证与具体影响记录在 [NOTICE.md](NOTICE.md)。本工程使用 MIT 许可证。
