package cn.mcmod.wiki.exporter.stage;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.ToolType;

import java.util.Set;

public final class ForgeBlockPlatform extends BlockPlatform {
    public static void install() {
        instance = new ForgeBlockPlatform();
    }

    @Override boolean hasBlockEntity(Block block) {
        return block.defaultBlockState().hasTileEntity();
    }

    @Override BlockEntity create(Block block, BlockGetter level) {
        return block.defaultBlockState().createTileEntity(level);
    }

    @Override void addMiningProperties(BlockState state, JsonObject mining) {
        ToolType tool = state.getHarvestTool();
        if (tool == null) return;
        JsonArray tools = mining.getAsJsonArray("preferred_tools");
        JsonPrimitive name = new JsonPrimitive(tool.getName());
        if (!tools.contains(name)) tools.add(name);
        int level = state.getHarvestLevel();
        if (state.requiresCorrectToolForDrops() && level >= 0) {
            mining.addProperty("required_mining_level", level);
        }
    }

    @Override void addToolTypes(ItemStack stack, Set<String> types) {
        stack.getToolTypes().stream().map(ToolType::getName).sorted().forEach(types::add);
    }
}
