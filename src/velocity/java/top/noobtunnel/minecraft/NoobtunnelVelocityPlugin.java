package top.noobtunnel.minecraft;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ListenerBoundEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.network.ListenerType;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.plugin.PluginManager;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Properties;

public final class NoobtunnelVelocityPlugin {
    private final ProxyServer proxy;
    private final Logger logger;
    private final Path directory;
    private final MinecraftWorker worker;

    @Inject
    public NoobtunnelVelocityPlugin(ProxyServer proxy, Logger logger, @DataDirectory Path directory) {
        this.proxy = proxy;
        this.logger = logger;
        this.directory = directory;
        worker = new MinecraftWorker(directory, logger::info, logger::warn);
    }

    @Subscribe
    public void onListenerBound(ListenerBoundEvent event) {
        if (event.getListenerType() != ListenerType.MINECRAFT) {
            return;
        }
        Properties config;
        try {
            config = ProxyPluginConfig.load(directory, "/velocity.properties");
        } catch (IOException | IllegalArgumentException e) {
            logger.warn("Could not read the Noobtunnel configuration.", e);
            return;
        }
        InetSocketAddress listener = event.getAddress();
        PluginManager plugins = proxy.getPluginManager();
        ClassLoader geyser = plugins.getPlugin("geyser").flatMap(PluginContainer::getInstance)
                .map(instance -> instance.getClass().getClassLoader()).orElse(null);
        BedrockSupport bedrock = BedrockSupport.detect(geyser, plugins.getPlugin("floodgate").isPresent(),
                listener.getPort(), logger::info, logger::debug);
        VoiceChatSupport voice = plugins.getPlugin(VoiceChatSupport.PLUGIN_ID).isPresent()
                ? VoiceChatSupport.detect(directory.resolveSibling(VoiceChatSupport.PLUGIN_ID), true,
                        listener.getHostString(), listener.getPort(), logger::info, logger::warn)
                : null;
        worker.start(config.getProperty("controller", "https://noobtunnel.top"),
                config.getProperty("server-name", "Velocity proxy"), listener.getHostString(), listener.getPort(), bedrock, voice);
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        worker.stop();
    }
}
