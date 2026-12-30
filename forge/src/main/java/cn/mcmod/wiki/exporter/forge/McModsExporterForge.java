package cn.mcmod.wiki.exporter.forge;

import cn.mcmod.wiki.exporter.ExportBootstrap;
import cn.mcmod.wiki.exporter.McModsExporter;
import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.stage.ForgeBlockPlatform;
import cn.mcmod.wiki.exporter.stage.JeiIngredientStage;
import cn.mcmod.wiki.exporter.stage.JeiRecipeGuiStage;
import cn.mcmod.wiki.exporter.task.ExportCoordinator;
import cn.mcmod.wiki.exporter.task.ExportPipeline;
import cn.mcmod.wiki.exporter.task.ExportStage;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import me.shedaniel.architectury.event.events.client.ClientLifecycleEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientChatEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.ExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.network.FMLNetworkConstants;
import org.apache.commons.lang3.tuple.Pair;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

@Mod(McModsExporter.MOD_ID)
public final class McModsExporterForge {
    public McModsExporterForge() {
        ModLoadingContext.get().registerExtensionPoint(
            ExtensionPoint.DISPLAYTEST,
            () -> Pair.of(
                () -> FMLNetworkConstants.IGNORESERVERONLY,
                (remoteVersion, server) -> true));
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ForgeBlockPlatform.install();
            ExportPipeline.registerJei(() -> McModsJeiPlugin.runtime() != null, config -> {
                List<ExportStage> stages = new ArrayList<>();
                stages.add(new JeiIngredientStage(config.profile().includesImages()));
                if (config.profile().includesImages()) stages.add(new JeiRecipeGuiStage());
                return stages;
            });
            MinecraftForge.EVENT_BUS.addListener(McModsExporterForge::onClientTick);
            MinecraftForge.EVENT_BUS.addListener(McModsExporterForge::onLogout);
            ClientLifecycleEvent.CLIENT_STOPPING.register(client -> ExportCoordinator.get().clientStopping());
            MinecraftForge.EVENT_BUS.addListener(McModsExporterForge::onClientChat);
        }
    }

    private static void onLogout(ClientPlayerNetworkEvent.LoggedOutEvent event) {
        McModsJeiPlugin.clearRuntime();
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            Minecraft client = Minecraft.getInstance();
            ClientPacketListener connection = client.getConnection();
            if (connection != null && connection.getCommands().getRoot().getChild("mcmods_export") == null) {
                // The client replaces this dispatcher on each server command sync.
                connection.getCommands().getRoot().addChild(LOCAL.getRoot().getChild("mcmods_export"));
            }
            ExportBootstrap.tick(client);
        }
    }

    private static final CommandDispatcher<SharedSuggestionProvider> LOCAL = createCommands();

    // Forge 36 has no RegisterClientCommandsEvent. Consume only our command locally.
    private static void onClientChat(ClientChatEvent event) {
        String message = event.getMessage();
        if (!message.equals("/mcmods_export") && !message.startsWith("/mcmods_export ")) return;
        event.setCanceled(true);
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection == null) return;
        try {
            LOCAL.execute(message.substring(1), connection.getSuggestionsProvider());
        } catch (CommandSyntaxException error) {
            feedback(new TextComponent(error.getMessage()));
        }
    }

    private static void feedback(Component message) {
        Minecraft client = Minecraft.getInstance();
        if (client.player != null) client.player.displayClientMessage(message, false);
    }

    private static CommandDispatcher<SharedSuggestionProvider> createCommands() {
        CommandDispatcher<SharedSuggestionProvider> dispatcher = new CommandDispatcher<>();
        dispatcher.register(
            LiteralArgumentBuilder.<SharedSuggestionProvider>literal("mcmods_export")
                .executes(context -> start(McModsExporterForge::feedback, "all", ExportProfile.ALL))
                .then(LiteralArgumentBuilder.<SharedSuggestionProvider>literal("status").executes(context -> {
                    feedback(new TextComponent("[mcmods_exporter] " + ExportCoordinator.get().status()));
                    return 1;
                }))
                .then(LiteralArgumentBuilder.<SharedSuggestionProvider>literal("cancel").executes(context -> {
                    boolean cancelled = ExportCoordinator.get().cancel();
                    feedback(new TextComponent(cancelled ? "[mcmods_exporter] 已请求取消。" : "[mcmods_exporter] 当前没有任务。"));
                    return cancelled ? 1 : 0;
                }))
                .then(RequiredArgumentBuilder.<SharedSuggestionProvider, String>argument("namespace", StringArgumentType.word())
                    .suggests((context, builder) -> {
                        builder.suggest("all");
                        ExportBootstrap.availableNamespaces().forEach(builder::suggest);
                        return builder.buildFuture();
                    })
                    .executes(context -> start(
                        McModsExporterForge::feedback,
                        StringArgumentType.getString(context, "namespace"),
                        ExportProfile.ALL
                    ))
                    .then(RequiredArgumentBuilder.<SharedSuggestionProvider, String>argument("profile", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            builder.suggest("all");
                            builder.suggest("data");
                            builder.suggest("images");
                            return builder.buildFuture();
                        })
                        .executes(context -> start(
                            McModsExporterForge::feedback,
                            StringArgumentType.getString(context, "namespace"),
                            ExportProfile.parse(StringArgumentType.getString(context, "profile"))
                        ))))
        );
        return dispatcher;
    }

    private static int start(Consumer<Component> notifier, String namespace, ExportProfile profile) {
        return ExportBootstrap.startManual(namespace, profile, notifier) ? 1 : 0;
    }
}
