# JEI 通用模板导出格式 v2

本文档描述当前 `mcmods_exporter` 的 JEI 配方 GUI 导出方式。该格式把配方类别、空白 GUI、槽位几何和具体配方材料拆开，使网站能够用同一模板渲染多条配方，并让 GUI 上的物品保持可点击。

## 1. 数据分层

导出数据分为四层：

1. 类别索引：记录 `recipe_type_id`、本地化标题、Recipe Catalyst、模板集合及配方集合路径。
2. 通用模板：记录空白背景、画布尺寸和全部可容纳槽位的坐标，不包含任何材料。
3. 配方绑定：记录具体配方使用哪个 `template_id`，以及每个 `slot_id` 应显示的材料候选。
4. 图像资源：每个模板对应一张独立的高分辨率空白背景 PNG。

文件结构：

```text
recipes/jei/categories.json
recipes/jei/templates/<namespace>/<recipe_type_path>.json
recipes/jei/recipes/<namespace>/<recipe_type_path>.json
recipes/jei/backgrounds/<namespace>/<recipe_type_path>/<template_id>.png
```

对应 Schema：

- [类别索引 v7](../schema/jei-categories.schema.json)
- [模板集合 v2](../schema/jei-templates.schema.json)
- [配方绑定集合 v2](../schema/jei-recipes.schema.json)

各文件的 `schema_version` 决定使用哪个 Schema。[兼容样例与验证流程](contract-validation.md)

旧的 `recipes/jei/layouts/**` 和 `schema/jei-layout.schema.json` 不再导出或维护。

## 2. ID 与作用域

### `recipe_type_id`

JEI 合成类别 ID，例如 `minecraft:crafting`。它表示“使用哪一种合成方式”，不是某一条具体配方。一种合成方式可以有多个模板。

### `template_id`

模板几何指纹，格式为 `template_<16 位十六进制>`。指纹只由排序后的槽位角色、名称、坐标、尺寸和完整槽位数量生成，不包含具体材料，因此材料变化不会产生新模板。

`template_id` 的业务作用域是 `recipe_type_id`。网站和数据库必须使用：

```text
(recipe_type_id, template_id)
```

作为模板唯一键，不应假设 `template_id` 单独全局唯一。

如果两个模板的背景像素碰巧相同，但 `template_id` 不同，导出器仍会分别输出两张背景图，确保一个背景文件只属于一个模板，避免网站导入时建立额外的多对多关系。

### `recipe_id` 与 `recipe_key`

- `recipe_id` 是原版或 JEI 提供的配方 ID；无法取得权威 ID 时会生成包内 ID。
- `recipe_key` 在一次导出中唯一，用于处理 JEI 返回重复 `recipe_id` 的情况。
- `recipe_id_source` 表示 ID 来自 `minecraft_recipe`、`jei_category` 或 `generated_index`。
- `recipe_id_canonical` 表示该 ID 是否适合作为跨导出包的稳定业务 ID。
- `source_mod_id` 取自权威 `recipe_id` 的命名空间，`source_mod_version` 取自当前已加载的 Mod；仅当 JEI 没有权威配方 ID 时才退回 `recipe_type_id` 命名空间，并在 `source_mod_id_source` 中说明。
- `underlying_recipe_type_id` 是 Minecraft `Recipe#getType()` 的注册 ID；它与 JEI 展示用的 `recipe_type_id` 不一定相同。

## 3. 导出过滤规则

导出指定 Mod 时，拥有权威 `recipe_id` 的 JEI 条目必须以该 ID 的命名空间为准。类别命名空间相同但配方 ID 属于其他 Mod 的条目不会导出。没有权威 ID 的 JEI 动态条目才使用 `recipe_type_id` 命名空间判断来源。

完成来源过滤后，导出器仅以权威 `recipe_id` 检测 JEI 的跨类别重复展示。同一 ID 出现在多个合成方式时只保留一个展示，选择顺序为：Minecraft 原版合成方式、配方所属 Mod 的原生合成方式、其他原生合成方式、配方所属 Mod 的兼容合成方式，最后才按发现顺序兜底。这个判断不再要求不同展示返回相同的 `underlying_recipe_type_id`。例如 `create:crafting/materials/experience_block` 同时出现在 `minecraft:crafting` 与 `create:automatic_shaped` 时，只保留 `minecraft:crafting`；真正拥有不同配方 ID 的 `create:mechanical_crafting` 配方不受影响。

`categories.json.filter_summary` 保存发现数、导出数，以及 `foreign_recipe_namespace`、`duplicate_recipe_id` 两种排除原因的汇总。网站应把它作为导入审计信息保存，不要把被排除条目重新补回。

## 4. 类别索引

`recipes/jei/categories.json` 使用 `mcmods-jei-categories/v7`。模板与配方绑定集合仍为 v2；类别索引版本独立演进。顶层包含：

- `categories[]`：每种合成方式的标题、尺寸、Catalyst、模板数和导出配方数。
- `recipes[]`：实际导出的配方快速索引，包含配方身份、规范化的有序/无序信息、模板与背景引用。
- `layout_sample_count`：具有可用布局的配方摘要数。包含只导出模板样本的展示总数见 `filter_summary.layout_sample_presentations`。
- `filter_summary.layout_sample_presentations`、`template_only_recipe_presentations`：分别记录布局样本和只导出模板的展示数；`configured_excluded_recipe_type_ids`、`configured_template_only_recipe_type_ids` 保留本次明确的类别过滤设置。

v7 每个类别新增 `export_mode=full|templates_only`、`recipes_omitted` 与 `source_recipe_count`。`source_recipe_count` 是完成来源过滤后的展示数；模板模式的 `recipe_count`、`exported_recipe_count` 均为 0，`recipes_omitted=true`，但模板和背景仍可用。对应模板集合与配方集合也带相同的模式字段，配方集合为 `count=0, recipes=[]`。消费者不能把这些零值解释为源游戏确实没有配方，也不能据此删除既有配方。`full` 模式的 `recipes_omitted=false`。

旧 v6 类别索引使用独立的 [`legacy/jei-categories-v6.schema.json`](../schema/legacy/jei-categories-v6.schema.json)，没有模板省略模式。消费者须按版本选择契约，v6 可按完整导出读取；不能把 v7 的版本字符串改成 v6，或为 v6 伪造 v7 的样本计数。未知主版本明确拒绝。

类别中的重要字段：

```json
{
  "recipe_type_id": "minecraft:crafting",
  "template_collection": "recipes/jei/templates/minecraft/crafting.json",
  "recipe_collection": "recipes/jei/recipes/minecraft/crafting.json",
  "template_count": 1,
  "background_count": 1,
  "export_mode": "full",
  "recipes_omitted": false,
  "source_recipe_count": 1200,
  "recipe_count": 1200,
  "exported_recipe_count": 1200,
  "image_scale": 4,
  "catalysts": []
}
```

`catalysts` 来自 JEI 正式注册的 Recipe Catalyst，用于表示打开或执行这种合成方式所需的工作台、机器或其他入口。不得通过类别标题或背景图片猜测 Catalyst。

## 5. 模板集合

每个 `recipe_type_id` 有一个模板集合文件，Schema 为 `mcmods-jei-template-collection/v2`：

```json
{
  "schema_version": "mcmods-jei-template-collection/v2",
  "recipe_type_id": "minecraft:crafting",
  "coordinate_space": "logical_pixels",
  "image_scale": 4,
  "canvas": { "x": 0, "y": 0, "width": 140, "height": 80 },
  "image_pixels": { "x": 0, "y": 0, "width": 560, "height": 320 },
  "content": { "x": 8, "y": 8, "width": 124, "height": 64 },
  "template_count": 1,
  "templates": []
}
```

- `canvas`、`content` 和槽位坐标使用 JEI 逻辑像素。
- `image_pixels` 是实际 PNG 像素尺寸。
- 当前 `image_scale` 为 `4`，网页应按 `canvas` 尺寸显示背景，而不是直接使用 PNG 的物理像素尺寸。

单个模板结构：

```json
{
  "schema_version": "mcmods-jei-layout-template/v2",
  "template_id": "template_0123456789abcdef",
  "background": "recipes/jei/backgrounds/minecraft/crafting/template_0123456789abcdef.png",
  "background_contains_ingredients": false,
  "slot_count": 10,
  "slots": [
    {
      "slot_id": "input_0",
      "role": "input",
      "coordinates_available": true,
      "rect": { "x": 18, "y": 18, "width": 18, "height": 18 },
      "visual_rect": { "x": 18, "y": 18, "width": 18, "height": 18 }
    }
  ]
}
```

`slot_id` 按 JEI 原始角色和屏幕位置稳定编号，例如 `input_0`、`input_1`、`output_0`。`jei_role` 保存这个用于身份与模板指纹的原始角色；`role` 是导出器加工后的业务语义，因此一个 `slot_id=output_1` 的槽位可以被标记为 `role=byproduct`。网站不得重新按照数组下标、材料数量或加工后的角色生成槽位 ID。

槽位角色可能为：

- `input`：输入材料；
- `output`：输出材料；
- `byproduct`：有 JEI 槽位名称、tooltip 或小于 100% 的非主输出概率作为证据的副产品；
- `catalyst`：配方内部催化剂槽位，与类别级 Recipe Catalyst 不同；
- `render_only`：只用于展示的数据。

`rect` 定位交互区域，`visual_rect` 定位材料的绘制区域，二者都以模板逻辑画布的左上角为原点。点击还取决于该配方绑定的 `clickable`。`coordinates_available=false` 时保留缺失状态。

在 1.18.2 分支中，Forge 使用 JEI 9.7.2.1001，Fabric 使用 JEI 10.2.1.1011。导出器按类别检查布局和绘图方法的重写情况。

- 构建器接口支持 `IFocusGroup` 和过渡期的焦点列表签名。普通槽位为 16×16，流体和自定义渲染器使用声明尺寸。槽框与覆盖层保留各自的偏移。
- 旧接口先调用 `setIngredients`，再把同一组材料交给 `setRecipe`。每个材料组按槽位编号分别分配输入和输出，保留空位与候选材料。旧版物品槽位的 `rect` 为 18×18，`visual_rect` 在四边各内缩 1 像素。Forge 流体组的刻度覆盖层按槽位原点绘制。
- 背景按底图、槽框、类别附加内容和覆盖层的顺序绘制。新版 `draw` 收到保留名称和角色的空槽位视图，旧版 `draw` 只收到配方、矩阵和屏幕外的鼠标坐标。

画布四周各留 4 个逻辑像素，按 4 倍分辨率输出透明 PNG。只有在此绘制期间，客户端才拦截直接绘制的物品、JEI 材料和概率文字。类别显式声明 `setShapeless` 可以补全未知布局的 `ordered=false`。已知配方类和序列化器的判定优先。

0.10.1 从 JEI 15 的槽位原点和声明尺寸取得材料绘制区域。普通槽位为 16×16，自定义渲染器可以声明其它尺寸，同一槽位的多个显式渲染器须声明相同尺寸。透明像素、容器填充高度以及渲染器自行绘制的内容取决于具体材料。底板与覆盖层由 JEI 按各自偏移绘入模板 PNG。此前 0.10.0 的 JEI 15.20.0.133 导出可能把局部底板与槽位坐标合并，产生跨越多个槽位的 `visual_rect`。按包来源识别受影响数据。其他 v2 来源仍可提供不同的交互与材料矩形。重新导出会为几何变更的模板生成新的 `template_id`，配方绑定引用同包模板。

## 6. 配方绑定集合

每个 `recipe_type_id` 有一个绑定集合文件，Schema 为 `mcmods-jei-recipe-collection/v2`：

导出器还支持按 `recipe_type_id` 设置 `templates_only`。此模式仍生成类别、Catalyst、背景和模板，但配方集合固定为 `count=0`、`recipes=[]`，并标记 `export_mode=templates_only` 与 `recipes_omitted=true`。配置方式与导入规则见 [`recipe-type-export-policy.md`](recipe-type-export-policy.md)。

```json
{
  "schema_version": "mcmods-jei-recipe-collection/v2",
  "recipe_type_id": "minecraft:crafting",
  "template_collection": "recipes/jei/templates/minecraft/crafting.json",
  "count": 1200,
  "recipes": []
}
```

单条配方只引用模板并绑定材料，不重复保存坐标：

```json
{
  "schema_version": "mcmods-jei-recipe-bindings/v2",
  "recipe_type_id": "minecraft:crafting",
  "recipe_id": "minecraft:stick",
  "recipe_id_source": "minecraft_recipe",
  "recipe_id_canonical": true,
  "source_mod_id": "minecraft",
  "source_mod_version": "1.20.1",
  "source_mod_id_source": "recipe_id_namespace",
  "origin_kind": "registered_recipe",
  "recipe_key": "minecraft:stick#000001",
  "template_id": "template_0123456789abcdef",
  "render_locale": "zh_cn",
  "layout_kind": "shaped",
  "ordered": true,
  "layout_classification_source": "recipe_class",
  "parameter_count": 0,
  "parameters": {},
  "binding_count": 10,
  "bindings": [
    {
      "slot_id": "input_0",
      "ingredient_present": true,
      "clickable": true,
      "alternatives": [
        { "type": "minecraft:item_stack", "item": "minecraft:oak_planks", "count": 1 }
      ]
    },
    {
      "slot_id": "input_1",
      "ingredient_present": false,
      "clickable": false,
      "placeholder_item": "minecraft:air",
      "alternatives": []
    }
  ]
}
```

`alternatives` 保存同一槽位可轮换展示的全部 Ingredient。网站可以按时间轮换，也可以展开成材料列表。可识别为物品 Tag 时，绑定还可能带有 `item_tag_equivalent`。

概率是具体配方数据，不参与模板指纹。导出器只从 JEI 最终展示层读取：优先解析槽位最终 tooltip；若模组把百分比直接画在类别 GUI 上，则捕获 JEI 分类绘制的百分比文字并按坐标关联到最近的输出槽。对应字段为：

- `chance_available`：是否取得可靠概率；
- `chance`：0 到 1 的规范化值；
- `chance_percent`：0 到 100 的百分值；
- `chance_comparator`：`exact`、`less_than` 等比较语义；
- `chance_source`：`jei_slot_tooltip` 或 `jei_category_drawn_text`；
- `chance_text`、`chance_texts`、`chance_translation_key`：JEI 原始显示文字及可用的多语言信息；
- `chance_render_x/y`：仅分类直接绘制概率时提供，供网站按原位置重绘。

导出器不会依赖 Create、Mekanism 等模组的私有配方类来猜概率。JEI 没有展示概率时输出 `chance_available=false`。多个必得输出仍为 `output`；只有明确证据成立时才改为 `byproduct`，依据保存在 `role_source`，该条配方识别到的角色保存在 binding 的 `semantic_role`。

`byproduct` 不参与模板指纹。相同 JEI 原始槽位几何始终得到相同 `template_id`；如果共享模板的任意配方证明某个固定输出槽是副产品槽，模板中的该槽位会统一升级为 `role=byproduct`。因此概率变化不会制造重复模板，网站也能把该物理槽位作为副产品槽管理。

## 7. 固定容量与动态容量

模板是否复用只看完整槽位结构，不看本配方实际用了几个槽位：

- 工作台始终容纳 3×3 输入槽和一个输出槽。木棍只使用两个输入槽，木门使用六个输入槽，但其余位置以 `minecraft:air` 绑定，因此二者共用一个模板。
- 机械动力 Mechanical Crafter 等动态布局可能因配方形状或机器容量产生不同的槽位坐标和数量，因此同一个 `recipe_type_id` 可以对应多个 `template_id`。
- 材料、数量、NBT 或 Tag 变化只改变 `bindings`，不会改变模板。

## 8. 空白背景规则

导出器先让 JEI 创建真实配方布局，再把每个槽位的显示内容覆盖为空，最后以 4 倍分辨率绘制背景。因此背景保留：

- GUI 面板和槽位框；
- 箭头、进度条、能量条和机器装饰；
- 由配方布局决定的动态槽位位置；

但不包含输入、输出或催化材料图标。`background_contains_ingredients` 固定为 `false`。

JEI 分类直接绘制的百分比属于具体配方，也会从通用背景中剥离，改由绑定字段交给网站绘制。因此共享模板不会把第一条配方的概率错误烘焙进所有配方。

## 9. 网站导入与渲染流程

建议导入顺序：

1. 读取 `categories.json`，以 `recipe_type_id` 建立类别。
2. 读取类别的模板集合，以 `(recipe_type_id, template_id)` 建立模板记录。
3. 把背景 PNG 存入对象存储或静态资源系统，数据库只保存资源引用和尺寸。
4. 读取配方集合，以 `recipe_key` 保存导出包内唯一配方记录。
5. 用 `(recipe_type_id, template_id, slot_id)` 校验每个绑定；引用不存在时应拒绝该配方或记录导入错误。
6. 网页按逻辑像素显示背景，再在对应槽位上叠加已导出的物品、流体或自定义 Ingredient 图标。

渲染伪代码：

```ts
const template = templates.get(`${recipe.recipe_type_id}:${recipe.template_id}`)

for (const binding of recipe.bindings) {
  if (!binding.ingredient_present) continue
  const slot = template.slotsById.get(binding.slot_id)
  const rect = slot.visual_rect ?? slot.rect
  drawIngredient(binding.alternatives[currentFrame], rect)
  if (binding.clickable) registerClickableArea(slot.rect, binding.alternatives)
}
```

可合并模板的检查只能作为管理工具提示，不能在导入时自动合并。只有确认槽位角色、名称、坐标、尺寸、背景语义和机器交互完全等价后，网站侧才可建立人工别名；原始 `(recipe_type_id, template_id)` 必须保留，以便重现导出结果和处理后续版本差异。
