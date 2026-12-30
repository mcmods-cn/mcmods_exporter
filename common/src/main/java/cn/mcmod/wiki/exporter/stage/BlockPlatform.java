package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import com.google.gson.JsonObject;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;

/** 1.16 has both vanilla EntityBlock factories and Forge state-dependent tile entities. */
class BlockPlatform {
    static BlockPlatform instance = new BlockPlatform();

    static boolean supports(ExportContext context, String stage, Block block) {
        try {
            return instance.hasBlockEntity(block);
        } catch (Throwable failure) {
            context.report().error(stage, "block_entity_factory", failure);
            return false;
        }
    }

    boolean hasBlockEntity(Block block) {
        return block instanceof EntityBlock;
    }

    BlockEntity create(Block block, BlockGetter level) {
        return ((EntityBlock) block).newBlockEntity(level);
    }

    void addMiningProperties(BlockState state, JsonObject mining) {}
    void addToolTypes(ItemStack stack, Set<String> types) {}
}
