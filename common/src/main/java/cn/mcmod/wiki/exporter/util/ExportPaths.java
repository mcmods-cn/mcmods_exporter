package cn.mcmod.wiki.exporter.util;

import net.minecraft.util.ResourceLocation;

import java.nio.file.Path;

public final class ExportPaths {
    private ExportPaths() {
    }

    public static Path idFile(Path root, String category, Integer size, ResourceLocation id, String extension) {
        Path base = size == null ? root.resolve(category) : root.resolve(category).resolve(Integer.toString(size));
        return safeResolve(namespaceRoot(base, id), id.getPath() + extension);
    }

    public static Path resourceFile(Path root, String rootFolder, ResourceLocation id) {
        return safeResolve(namespaceRoot(root.resolve(rootFolder), id), id.getPath());
    }

    public static Path namespaceRoot(Path base, ResourceLocation id) {
        if (!id.getNamespace().matches("[a-z0-9_-][a-z0-9_.-]*")) {
            throw new IllegalArgumentException("Invalid resource namespace");
        }
        return safeResolve(base, id.getNamespace());
    }

    public static Path safeResolve(Path root, String relative) {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path resolved = normalizedRoot.resolve(relative.replace('\\', '/')).normalize();
        if (!resolved.startsWith(normalizedRoot)) {
            throw new IllegalArgumentException("Unsafe export path: " + relative);
        }
        return resolved;
    }
}
