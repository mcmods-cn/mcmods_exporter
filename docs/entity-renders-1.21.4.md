# Minecraft 1.21.4 生物渲染图

1.21.4 的 `InventoryScreen.renderEntityInInventory` 通过渲染分发器创建并渲染实体状态。离屏目标与主窗口的裁剪坐标不同，因此使用不启用主窗口裁剪的入口。静态 OBJ 单独创建并提取 `LivingEntityRenderState`，清零行走动画与头部角度，以基础模型空闲姿势导出顶点、UV 和材质引用。

导出器现在直接调用无 Scissor 的底层实体渲染入口，并自行设置固定的斜向身体、头部和相机角度。输出仍位于：

```text
entities/renders/32/<namespace>/<path>.png
entities/renders/128/<namespace>/<path>.png
entities/renders/256/<namespace>/<path>.png
```

每张实体图写盘前都会检查 Alpha 通道。全透明图会抛出导出错误，不会再计入 `manifest.json` 中 `entity_renders.images` 的成功数量。

网站端应保留 PNG Alpha 通道，不要增加黑色底色。展示时可使用 CSS 棋盘格或网站主题背景，以便区分透明区域。
