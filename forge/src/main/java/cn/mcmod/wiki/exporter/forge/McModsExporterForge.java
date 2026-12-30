package cn.mcmod.wiki.exporter.forge;

import cn.mcmod.wiki.exporter.ExportBootstrap;
import cn.mcmod.wiki.exporter.McModsExporter;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportCoordinator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

@Mod(modid = McModsExporter.MOD_ID, version = McModsExporter.VERSION, name = "mcmods_exporter",
    clientSideOnly = true, acceptableRemoteVersions = "*", acceptedMinecraftVersions = "[1.12.2]",
    dependencies = "required-after:jei")
public final class McModsExporterForge {
    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        MinecraftForge.EVENT_BUS.register(this);
        ClientCommandHandler.instance.registerCommand(new ExportCommand());
        ((IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager())
            .registerReloadListener(manager -> ExportCoordinator.get().cancel());
    }

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) ExportBootstrap.tick(Minecraft.getMinecraft());
    }

    private static final class ExportCommand extends CommandBase {
        @Override public String getName() { return "mcmods_export"; }
        @Override public int getRequiredPermissionLevel() { return 0; }
        @Override public String getUsage(ICommandSender sender) {
            return "/mcmods_export <modid[,modid]|all> [data|images|all] | status | cancel";
        }

        @Override public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
            ExportCoordinator coordinator = ExportCoordinator.get();
            if (args.length == 1 && "status".equals(args[0])) {
                sender.sendMessage(new TextComponentString(coordinator.status()));
            } else if (args.length == 1 && "cancel".equals(args[0])) {
                sender.sendMessage(new TextComponentString(coordinator.cancel() ? "Cancelling export" : coordinator.status()));
            } else if (args.length < 1 || args.length > 2 || !args[0].matches("[a-z0-9_.-]+(,[a-z0-9_.-]+)*")
                    || args.length == 2 && !Arrays.asList("all", "data", "images").contains(args[1])) {
                sender.sendMessage(new TextComponentString(getUsage(sender)));
            } else {
                ExportBootstrap.startManual(args[0], args.length == 2 ? ExportProfile.parse(args[1]) : null, sender::sendMessage);
            }
        }

        @Override public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args, BlockPos pos) {
            if (args.length == 1) {
                Set<String> suggestions = ExportBootstrap.availableNamespaces();
                suggestions.addAll(Arrays.asList("status", "cancel", "all"));
                return getListOfStringsMatchingLastWord(args, suggestions);
            }
            return getListOfStringsMatchingLastWord(args, "all", "data", "images");
        }
    }
}
