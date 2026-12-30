package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.StageResult;
import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import java.util.Iterator;
import java.util.Map;

public class ItemIconStage implements ExportStage {
    public static final String ID = "item_icons";
    private final boolean blocks;
    private Iterator<Map.Entry<ResourceLocation, ItemStack>> rows;

    public ItemIconStage() { this(false); }
    ItemIconStage(boolean blocks) { this.blocks = blocks; }
    @Override public String id() { return blocks ? "block_icons" : ID; }
    @Override public void start(ExportContext context) {
        rows = RegistryDataStage.itemRows(context, blocks).iterator();
    }

    @Override public StageResult step(ExportContext context) {
        if (!rows.hasNext()) return StageResult.DONE;
        Map.Entry<ResourceLocation, ItemStack> row = rows.next();
        if (row.getValue().isEmpty()) return StageResult.MORE_WORK;
        for (int size : context.config().imageSizes()) {
            try {
                OffscreenRenderer.renderItem(row.getValue().copy(), size,
                    ExportPaths.idFile(context.root(), blocks ? "icons/blocks" : "icons/items", size, row.getKey(), ".png"));
                context.report().addCount(id(), "images", 1);
            } catch (Throwable failure) { context.report().error(id(), row.getKey(), failure); }
        }
        return StageResult.MORE_WORK;
    }
}
