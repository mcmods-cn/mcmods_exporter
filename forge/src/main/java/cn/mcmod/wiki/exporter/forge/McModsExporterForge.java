package cn.mcmod.wiki.exporter.forge;

import cn.mcmod.wiki.exporter.ExportBootstrap;
import cn.mcmod.wiki.exporter.McModsExporter;
import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.stage.ForgeJeiPlatform;
import cn.mcmod.wiki.exporter.task.ExportCoordinator;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.architectury.event.events.client.ClientLifecycleEvent;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;

import java.util.function.Consumer;

@Mod(McModsExporter.MOD_ID)
public final class McModsExporterForge {
    public McModsExporterForge() {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ForgeJeiPlatform.install();
            MinecraftForge.EVENT_BUS.addListener(McModsExporterForge::onClientTick);
            MinecraftForge.EVENT_BUS.addListener(McModsExporterForge::onLogout);
            ClientLifecycleEvent.CLIENT_STOPPING.register(client -> ExportCoordinator.get().clientStopping());
            MinecraftForge.EVENT_BUS.addListener(McModsExporterForge::onRegisterCommands);
        }
    }

    private static void onLogout(ClientPlayerNetworkEvent.LoggedOutEvent event) {
        McModsJeiPlugin.clearRuntime();
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ExportBootstrap.tick(net.minecraft.client.Minecraft.getInstance());
        }
    }

    private static void onRegisterCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(
            Commands.literal("mcmods_export")
                .executes(context -> start(message -> context.getSource().sendSuccess(message, false), "all", ExportProfile.ALL))
                .then(Commands.literal("status").executes(context -> {
                    context.getSource().sendSuccess(new TextComponent("[mcmods_exporter] " + ExportCoordinator.get().status()), false);
                    return 1;
                }))
                .then(Commands.literal("cancel").executes(context -> {
                    boolean cancelled = ExportCoordinator.get().cancel();
                    context.getSource().sendSuccess(new TextComponent(cancelled ? "[mcmods_exporter] 已请求取消。" : "[mcmods_exporter] 当前没有任务。"), false);
                    return cancelled ? 1 : 0;
                }))
                .then(Commands.argument("namespace", StringArgumentType.word())
                    .suggests((context, builder) -> {
                        builder.suggest("all");
                        ExportBootstrap.availableNamespaces().forEach(builder::suggest);
                        return builder.buildFuture();
                    })
                    .executes(context -> start(
                        message -> context.getSource().sendSuccess(message, false),
                        StringArgumentType.getString(context, "namespace"),
                        ExportProfile.ALL
                    ))
                    .then(Commands.argument("profile", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            builder.suggest("all");
                            builder.suggest("data");
                            builder.suggest("images");
                            return builder.buildFuture();
                        })
                        .executes(context -> start(
                            message -> context.getSource().sendSuccess(message, false),
                            StringArgumentType.getString(context, "namespace"),
                            ExportProfile.parse(StringArgumentType.getString(context, "profile"))
                        ))))
        );
    }

    private static int start(Consumer<Component> notifier, String namespace, ExportProfile profile) {
        return ExportBootstrap.startManual(namespace, profile, notifier) ? 1 : 0;
    }
}
