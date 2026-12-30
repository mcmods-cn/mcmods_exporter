package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.util.ExportFiles;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import net.minecraft.client.resources.IResource;
import net.minecraft.util.ResourceLocation;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

final class BlockEntityTextureResolver {
    static <T> List<T> fields(Object renderer, Class<T> type) {
        Set<T> result = new LinkedHashSet<>();
        for (Class<?> c = renderer.getClass(); c != null; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                boolean array = field.getType().isArray();
                if (!type.isAssignableFrom(array ? field.getType().getComponentType() : field.getType())) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(renderer);
                    if (value == null) continue;
                    if (array) {
                        for (Object v : (Object[]) value) if (v != null) result.add(type.cast(v));
                    } else result.add(type.cast(value));
                } catch (ReflectiveOperationException | SecurityException ignored) {}
            }
        }
        return new ArrayList<>(result);
    }

    static List<ResourceLocation> textures(Object renderer) {
        List<ResourceLocation> result = fields(renderer, ResourceLocation.class);
        result.removeIf(tex -> !tex.getPath().endsWith(".png") || !tex.getPath().startsWith("textures/"));
        result.sort(Comparator.comparing(ResourceLocation::toString));
        return result;
    }

    static Path copy(ExportContext context, ResourceLocation texture) throws IOException {
        Path target = ExportPaths.resourceFile(context.root(), "assets", texture);
        if (!Files.exists(target)) {
            try (IResource source = context.minecraft().getResourceManager().getResource(texture)) {
                ExportFiles.copy(target, source::getInputStream);
            }
        }
        return target;
    }
}
