package cn.mcmod.wiki.exporter.stage;

import com.google.gson.JsonObject;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Material;
import net.minecraftforge.common.ToolType;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class ForgeBlockPlatformTest {
    @Test
    void recognizesForgeFactoriesAndHarvestPropertiesWithoutVanillaEntityBlock() {
        Bootstrap.bootStrap();
        Block block = new Block(Block.Properties.of(Material.STONE).requiresCorrectToolForDrops()) {
            @Override public boolean hasTileEntity(BlockState state) { return true; }
            @Override public BlockEntity createTileEntity(BlockState state, BlockGetter level) {
                return new ChestBlockEntity();
            }
            @Override public ToolType getHarvestTool(BlockState state) { return ToolType.PICKAXE; }
            @Override public int getHarvestLevel(BlockState state) { return 3; }
        };
        ForgeBlockPlatform platform = new ForgeBlockPlatform();
        assertTrue(platform.hasBlockEntity(block));
        assertTrue(platform.create(block, null) instanceof ChestBlockEntity);
        JsonObject mining = RegistryPropertyExtractor.normalizeBlockMining(Collections.emptyList(), true);
        platform.addMiningProperties(block.defaultBlockState(), mining);
        assertEquals(3, mining.get("required_mining_level").getAsInt());
        assertEquals("pickaxe", mining.getAsJsonArray("preferred_tools").get(0).getAsString());
    }
}
