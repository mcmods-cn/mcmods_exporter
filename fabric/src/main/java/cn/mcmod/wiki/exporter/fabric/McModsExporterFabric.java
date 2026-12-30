package cn.mcmod.wiki.exporter.fabric;

import cn.mcmod.wiki.exporter.ExportBootstrap;
import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.stage.FabricJeiPlatform;
import cn.mcmod.wiki.exporter.task.ExportCoordinator;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v1.ClientCommandManager;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;

public final class McModsExporterFabric implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        FabricJeiPlatform.install();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> McModsJeiPlugin.clearRuntime());
        ClientTickEvents.END_CLIENT_TICK.register(ExportBootstrap::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> ExportCoordinator.get().clientStopping());
        ClientCommandManager.DISPATCHER.register(
            ClientCommandManager.literal("mcmods_export")
                .executes(context -> start(context.getSource()::sendFeedback, "all", ExportProfile.ALL))
                .then(ClientCommandManager.literal("status").executes(context -> {
                    context.getSource().sendFeedback(new TextComponent("[mcmods_exporter] " + ExportCoordinator.get().status()));
                    return 1;
                }))
                .then(ClientCommandManager.literal("cancel").executes(context -> {
                    boolean cancelled = ExportCoordinator.get().cancel();
                    context.getSource().sendFeedback(new TextComponent(cancelled ? "[mcmods_exporter] 已请求取消。" : "[mcmods_exporter] 当前没有任务。"));
                    return cancelled ? 1 : 0;
                }))
                .then(ClientCommandManager.argument("namespace", StringArgumentType.word())
                    .suggests((context, builder) -> {
                        builder.suggest("all");
                        ExportBootstrap.availableNamespaces().forEach(builder::suggest);
                        return builder.buildFuture();
                    })
                    .executes(context -> start(
                        context.getSource()::sendFeedback,
                        StringArgumentType.getString(context, "namespace"),
                        ExportProfile.ALL
                    ))
                    .then(ClientCommandManager.argument("profile", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            builder.suggest("all");
                            builder.suggest("data");
                            builder.suggest("images");
                            return builder.buildFuture();
                        })
                        .executes(context -> start(
                            context.getSource()::sendFeedback,
                            StringArgumentType.getString(context, "namespace"),
                            ExportProfile.parse(StringArgumentType.getString(context, "profile"))
                        ))))
        );
    }

    private static int start(java.util.function.Consumer<Component> notifier, String namespace, ExportProfile profile) {
        return ExportBootstrap.startManual(namespace, profile, notifier) ? 1 : 0;
    }
}
