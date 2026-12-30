package cn.mcmod.wiki.exporter.stage;

import net.minecraft.util.ResourceLocation;
import java.util.Locale;

/** Forge dimensions have numeric IDs. Only the three vanilla IDs have fixed names. */
final class WorldgenRegistryDefinitions {
    static ResourceLocation dimension(String name, int id) {
        switch (id) {
            case -1: return new ResourceLocation("minecraft:the_nether");
            case 0: return new ResourceLocation("minecraft:overworld");
            case 1: return new ResourceLocation("minecraft:the_end");
            default: return named(name, "forge");
        }
    }

    static ResourceLocation named(String name, String defaultNamespace) {
        String[] parts = name.toLowerCase(Locale.ROOT).split(":", 2);
        String namespace = parts.length > 1 && parts[0].matches("[a-z0-9_-][a-z0-9_.-]*") ? parts[0] : defaultNamespace;
        return new ResourceLocation(namespace, ClassicStacks.path(parts[parts.length - 1]));
    }
}
