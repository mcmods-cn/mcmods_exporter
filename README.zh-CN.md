# mcmods_exporter

这是一个为百科网站批量建档准备数据的客户端 Mod。它在游戏内把运行时对象整理为稳定、精简的数据结构，并把当前生效资源和真实客户端渲染结果打包成 ZIP，避免上传后再反编译 Mod、猜测资源覆盖关系或重复做格式转换。

本分支适用于 Minecraft 1.12.2、Forge 14.23.5.2860、Java 8 和 JEI 4.16.1.302。构建与本地验证见 [README](README.md)。

## 经典版数据约定

- 注册表保留基础 ID 和可枚举变体。子物品路径例如 `minecraft:wool/__meta/14`。NBT 变体另有 `/nbt_<摘要>` 后缀。注册行记录原注册 ID、元数据和可用的 SNBT。图标、创造栏、配方候选、矿物词典和 JEI 绑定共用此映射。
- Forge 矿物词典标签使用 `forge:oredict/ingot_copper` 等规范 ID，另存原始名称。流体采用默认注册名。提示文本使用当前客户端语言，名称和进度文本按语言解析。
- 世界生成阶段收集生物群系、刷怪表、维度、顶层结构和战利品。1.12.2 缺少现代配置地物和菜单注册表，能力清单会说明缺失。村民交易按职业、生涯、等级和交易工厂进行固定种子采样。
- 实体和方块实体 OBJ 来自可读取的 `ModelBase` 方盒、子节点变换、UV 和法线。动画、装备和特殊绘制层可能无法转换。请检查 `model_available` 和清单中的错误记录。

## 安装和手动导出

1. 将导出器和 1.12.2 版 JEI 放入 Forge 实例的 `mods/`。
2. 加载目标 Mod 及需要采集的资源包。如需其翻译，再启用 i18n 自动汉化更新 Mod。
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
-Dmcmods.export.recipeTypes.exclude=examplemod:assembly
-Dmcmods.export.recipeTypes.templateOnly=minecraft:anvil
```

参数说明：

- `auto`：进入世界并建立连接后等待 40 个客户端 tick；选择 JEI 模块时还会等待 JEI runtime 就绪。任务创建失败会按 40 tick 起步的退避重试，最长间隔 1 分钟（按 20 TPS 计算）。任务一旦被接受，后续打包失败或取消保留暂存目录，修复后可手动重试。遇到特殊服务器同步延迟时，可在需要的配方和标签可见后手动导出。
- `namespaces`：逗号分隔；留空或 `all` 表示全部。
- `output`：相对路径以游戏目录为基准，也可用绝对路径。
- `languages`：额外要求输出的语言；导出器还会自动发现目标 Mod 当前资源栈内的全部 `lang/*.lang`，`en_us` 总会作为回退语言加入。
- `recipeTypes.exclude`：完全排除指定的 `recipe_type_id`。
- `recipeTypes.templateOnly`：保留类别、Catalyst、背景 GUI 与模板，但不导出具体配方；适合铁砧等动态条目很多的类别。

- `profile`：`data`、`images` 或 `all`。
- `modules`：逗号分隔的模块 ID；留空或 `all` 表示启用当前 profile 允许的全部模块。可选值为 `compatibility`、`registries`、`associations`、`trades`、`tags`、`recipes`、`advancements`、`worldgen`、`resources`、`block_entity_models`、`entity_models`、`item_icons`、`block_icons`、`effect_icons`、`jei`、`entity_renders`。语言模块始终启用，保证名称引用可解析。
- `sizes`：会保留用户增加的尺寸，同时始终包含需求规定的 32、128、256。
- `tickBudgetMs`：每个客户端 tick 的软时间预算，范围 1–100 ms。调度器在两步之间检查时间。注册表逐对象采集，战利品表逐项处理，语言阶段逐语言处理。资源逐文件查找、复制和追踪依赖，索引逐条组装。单次资源调用、整份 JSON 写入及渲染仍可能超过预算。最终压缩、CRC 校验与暂存清理在后台执行。[实测与测量口径](docs/contract-validation.md#resource-scheduling-comparison)
- `exit`：仅自动模式生效，ZIP 成功生成后关闭客户端；打包失败时保留客户端与暂存目录，便于排查。

首次运行会生成 `config/mcmods_exporter.properties`，可填写同名配置键。JVM `-D` 参数优先于配置文件。[配置文件与配方过滤规则](docs/recipe-type-export-policy.md)

自动导出会等待玩家进入世界。渲染需要客户端 OpenGL 上下文。

## i18n 资源包

按低到高的优先级扫描生效资源栈。每个资源包内先处理 `en_US.lang`、`zh_CN.lang` 等旧式名称，再处理小写名称。按第一个等号分隔翻译键与文本，输出到 `translations/<locale>.json`。其他命名空间的翻译只用于解析依赖文本。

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
data/<namespace>/loot_tables/...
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

索引 JSON 使用 UTF-8。切换世界、连接断开或资源重载会取消尚未发布的任务。阶段状态、计数和错误样本写入 `manifest.json`。ZIP 压缩、CRC 校验、发布与暂存清理沿用 0.10.2 流程。

## JEI 配方布局

插件从 JEI 注册表获取类别、配方包装器和工作台。每条配方依次调用 `getIngredients` 和 `setRecipe`，记录物品、流体和自定义原料的槽位。默认物品槽的外框为 18×18，内容在各边内缩 1 像素。流体保留实际容量和覆盖层。配方 ID 优先读取 Forge 注册名或 JEI 工作台包装器的注册名，其他条目使用标记为非权威的类别序号。

背景按类别的原始像素尺寸绘制。绘制次序为类别底图、槽位背景及覆盖层、类别附加图形和包装器说明。渲染器跳过槽内原料绘制。第三方自行在说明层绘制的内容仍可能出现。不同像素或槽位布局会得到不同模板，具体原料通过 `slot_id` 绑定。详见 [模板协议](docs/jei-template-export-v1.md)。

公开能力以 `compatibility/capabilities.json` 为准。完整导出应使用 `all`。仅选 `data` 会省略图片和 JEI 背景布局。单个第三方回调失败后其他对象仍可继续导出，请同时核对阶段和 `error_count`。
