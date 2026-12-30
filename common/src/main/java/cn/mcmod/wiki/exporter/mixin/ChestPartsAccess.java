package cn.mcmod.wiki.exporter.mixin;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.blockentity.ChestRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChestRenderer.class)
public interface ChestPartsAccess {
    @Accessor("lid") ModelPart mcmods$lid();
    @Accessor("bottom") ModelPart mcmods$bottom();
    @Accessor("lock") ModelPart mcmods$lock();
    @Accessor("doubleLeftLid") ModelPart mcmods$doubleLeftLid();
    @Accessor("doubleLeftBottom") ModelPart mcmods$doubleLeftBottom();
    @Accessor("doubleLeftLock") ModelPart mcmods$doubleLeftLock();
    @Accessor("doubleRightLid") ModelPart mcmods$doubleRightLid();
    @Accessor("doubleRightBottom") ModelPart mcmods$doubleRightBottom();
    @Accessor("doubleRightLock") ModelPart mcmods$doubleRightLock();
}
