package top.noobtunnel.minecraft;

import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.Objects;
import java.util.logging.Level;

public final class NoobtunnelPlugin extends JavaPlugin {
    private MinecraftWorker worker;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        MinecraftWorker tunnel = new MinecraftWorker(getDataFolder().toPath(), getLogger()::info, getLogger()::warning);
        worker = tunnel;
        scheduleStartup(() -> {
            int port = getServer().getPort();
            String bind = Objects.toString(getServer().getIp(), "");
            String controller = getConfig().getString("controller", "https://noobtunnel.top");
            String name = getConfig().getString("server-name", "Minecraft server");
            PluginManager plugins = getServer().getPluginManager();
            Plugin geyser = plugins.getPlugin("Geyser-Spigot");
            ClassLoader geyserLoader = geyser != null && geyser.isEnabled() ? geyser.getClass().getClassLoader() : null;
            BedrockSupport bedrock = BedrockSupport.detect(geyserLoader, plugins.isPluginEnabled("floodgate"), port,
                    getLogger()::info, (message, error) -> getLogger().log(Level.FINE, message, error));
            Plugin voiceChat = plugins.getPlugin(VoiceChatSupport.PLUGIN_ID);
            VoiceChatSupport voice = voiceChat != null && voiceChat.isEnabled()
                    ? VoiceChatSupport.detect(voiceChat.getDataFolder().toPath(), false, bind, port,
                            getLogger()::info, getLogger()::warning)
                    : null;
            tunnel.start(controller, name, bind, port, bedrock, voice);
        });
    }

    private void scheduleStartup(Runnable startup) {
        Server server = getServer();
        Method getGlobalScheduler;
        try {
            // Look up the modern scheduler at runtime so older Bukkit APIs can load the plugin.
            getGlobalScheduler = Server.class.getMethod("getGlobalRegionScheduler");
        } catch (NoSuchMethodException e) {
            server.getScheduler().runTask(this, startup);
            return;
        }
        try {
            Method execute = getGlobalScheduler.getReturnType().getMethod("execute", Plugin.class, Runnable.class);
            execute.invoke(getGlobalScheduler.invoke(server), this, startup);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not schedule Noobtunnel startup on the global region", e);
        }
    }

    @Override
    public void onDisable() {
        if (worker != null) {
            worker.stop();
        }
    }
}
