package cn.mcmod.wiki.exporter.mixin;

import net.minecraft.util.WeighedRandom.WeighedRandomItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(WeighedRandomItem.class)
public interface SpawnWeightAccess {
    @Accessor("weight") int mcmods$weight();
}
