package cn.mcmod.wiki.exporter.mixin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerResources;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MinecraftServer.class)
public interface ServerResourcesAccess {
    @Accessor("resources") ServerResources mcmods$resources();
}
