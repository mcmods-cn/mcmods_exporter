package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.StageResult;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class BlockIconStage implements ExportStage {
    public static final String ID = "block_icons";
    private final List<Entry> entries = new ArrayList<>();
    private int index;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void start(ExportContext context) {
        Registry.BLOCK.entrySet().stream()
            .filter(entry -> context.matches(entry.getKey().location()))
            .sorted(Comparator.comparing(entry -> entry.getKey().location().toString()))
            .forEach(entry -> entries.add(new Entry(entry.getKey().location(), entry.getValue())));
    }

    @Override
    public StageResult step(ExportContext context) {
        if (index >= entries.size()) {
            return StageResult.DONE;
        }
        Entry entry = entries.get(index++);
        try {
            Item item = entry.block.asItem();
            if (item == Items.AIR) {
                context.report().addCount(ID, "without_item_form", 1);
            } else {
                ItemStack stack = item.getDefaultInstance();
                for (int size : context.config().imageSizes()) {
                    OffscreenRenderer.renderItem(stack, size, ExportPaths.idFile(context.root(), "icons/blocks", size, entry.id, ".png"));
                    context.report().addCount(ID, "images", 1);
                }
                context.report().addCount(ID, "blocks", 1);
            }
        } catch (Throwable throwable) {
            context.report().error(ID, entry.id, throwable);
        }
        return index >= entries.size() ? StageResult.DONE : StageResult.MORE_WORK;
    }

    @Override
    public String progress() {
        return index + "/" + entries.size();
    }

    private static final class Entry {
        private final ResourceLocation id;
        private final Block block;

        private Entry(ResourceLocation id, Block block) {
            this.id = id;
            this.block = block;
        }

        public ResourceLocation id() { return id; }
        public Block block() { return block; }
    }
}
