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
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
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
            config = loadConfig();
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
        worker.start(config.getProperty("controller", "https://noobtunnel.top"),
                config.getProperty("server-name", "Velocity proxy"), listener.getHostString(), listener.getPort(), bedrock);
    }

    private Properties loadConfig() throws IOException {
        Files.createDirectories(directory);
        Path config = directory.resolve("config.properties");
        if (Files.notExists(config)) {
            try (InputStream defaults = getClass().getResourceAsStream("/velocity.properties")) {
                if (defaults == null) {
                    throw new IOException("Missing default Velocity configuration");
                }
                Files.copy(defaults, config);
            }
        }
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(config)) {
            properties.load(input);
        }
        return properties;
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        worker.stop();
    }
}
