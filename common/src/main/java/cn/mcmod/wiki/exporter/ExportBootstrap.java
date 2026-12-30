package cn.mcmod.wiki.exporter;

import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportCoordinator;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.client.Minecraft;
import net.minecraft.util.text.ITextComponent;

import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

public final class ExportBootstrap {
    private static final int READY_TICKS = 40;
    private static final int MAX_RETRY_TICKS = 20 * 60;
    private static boolean automaticStarted;
    private static int ticksUntilAttempt = READY_TICKS;
    private static int retryDelay = READY_TICKS;

    private ExportBootstrap() {
    }

    public static void tick(Minecraft minecraft) {
        ExportCoordinator.get().tick();
        if (automaticStarted || !ExportConfig.autoEnabled()) {
            return;
        }
        if (minecraft.world == null || minecraft.getConnection() == null) {
            ticksUntilAttempt = READY_TICKS;
            retryDelay = READY_TICKS;
            return;
        }
        if (--ticksUntilAttempt > 0) {
            return;
        }
        ticksUntilAttempt = READY_TICKS;
        if (ExportCoordinator.get().isBusy()) {
            return;
        }
        try {
            ExportConfig config = ExportConfig.fromSystemProperties(minecraft.gameDir.toPath(), true, null, null);
            if (config.moduleEnabled("jei") && McModsJeiPlugin.runtime() == null) {
                return;
            }
            automaticStarted = ExportCoordinator.get().request(minecraft, config, automaticNotifier(minecraft));
        } catch (RuntimeException exception) {
            McModsExporter.LOGGER.warn("Could not read automatic export configuration", exception);
        }
        if (!automaticStarted) {
            ticksUntilAttempt = retryDelay;
            retryDelay = Math.min(MAX_RETRY_TICKS, retryDelay * 2);
        }
    }

    public static boolean startManual(String namespace, ExportProfile profile, Consumer<ITextComponent> notifier) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.world == null) {
            notifier.accept(new TextComponentString("[mcmods_exporter] 请先进入一个世界，确保配方、进度和动态标签已同步。"));
            return false;
        }
        ExportConfig config = ExportConfig.fromSystemProperties(minecraft.gameDir.toPath(), false, namespace, profile);
        return ExportCoordinator.get().request(minecraft, config, notifier);
    }

    public static Set<String> availableNamespaces() {
        TreeSet<String> result = new TreeSet<>(Loader.instance().getIndexedModList().keySet());
        ForgeRegistries.ITEMS.getKeys().forEach(id -> result.add(id.getNamespace()));
        ForgeRegistries.BLOCKS.getKeys().forEach(id -> result.add(id.getNamespace()));
        ForgeRegistries.ENTITIES.getKeys().forEach(id -> result.add(id.getNamespace()));
        result.remove(McModsExporter.MOD_ID);
        return result;
    }

    private static Consumer<ITextComponent> automaticNotifier(Minecraft minecraft) {
        return component -> {
            McModsExporter.LOGGER.info(component.getUnformattedText());
            if (minecraft.player != null) {
                minecraft.player.sendMessage(component);
            }
        };
    }
}
