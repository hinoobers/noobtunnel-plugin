package top.noobtunnel.minecraft;

import net.md_5.bungee.api.config.ListenerInfo;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.api.plugin.PluginManager;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.logging.Level;
import java.util.stream.Collectors;

public final class NoobtunnelBungeePlugin extends Plugin {
    private MinecraftWorker worker;

    @Override
    public void onEnable() {
        Path directory = getDataFolder().toPath();
        Properties config;
        InetSocketAddress listener;
        try {
            config = ProxyPluginConfig.load(directory, "/bungee.properties");
            listener = selectListener(config.getProperty("listener-port", "0").trim());
        } catch (IOException | IllegalArgumentException e) {
            getLogger().warning("Could not start Noobtunnel: " + e.getMessage());
            return;
        }

        PluginManager plugins = getProxy().getPluginManager();
        Plugin geyser = plugins.getPlugin("Geyser-BungeeCord");
        ClassLoader geyserLoader = geyser == null ? null : geyser.getClass().getClassLoader();
        BedrockSupport bedrock = BedrockSupport.detect(geyserLoader, plugins.getPlugin("floodgate") != null,
                listener.getPort(), getLogger()::info, (message, error) -> getLogger().log(Level.FINE, message, error));
        Plugin voiceChat = plugins.getPlugin(VoiceChatSupport.PLUGIN_ID);
        VoiceChatSupport voice = null;
        if (voiceChat != null) {
            // Simple Voice Chat uses the first BungeeCord listener for its inherited bind and port.
            SocketAddress first = getProxy().getConfig().getListeners().stream().findFirst()
                    .map(ListenerInfo::getSocketAddress).orElse(null);
            InetSocketAddress voiceDefault = first instanceof InetSocketAddress ? (InetSocketAddress) first : null;
            voice = VoiceChatSupport.detect(voiceChat.getDataFolder().toPath(), true,
                    voiceDefault == null ? null : voiceDefault.getHostString(),
                    voiceDefault == null ? 0 : voiceDefault.getPort(), getLogger()::info, getLogger()::warning);
        }
        worker = new MinecraftWorker(directory, getLogger()::info, getLogger()::warning);
        worker.start(config.getProperty("controller", "https://noobtunnel.top"),
                config.getProperty("server-name", "Minecraft proxy"), listener.getHostString(), listener.getPort(), bedrock, voice);
    }

    private InetSocketAddress selectListener(String value) {
        int port = Integer.parseInt(value);
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("listener-port must be between 0 and 65535");
        }
        List<InetSocketAddress> matches = getProxy().getConfig().getListeners().stream()
                .map(ListenerInfo::getSocketAddress)
                .filter(InetSocketAddress.class::isInstance)
                .map(InetSocketAddress.class::cast)
                .filter(address -> address.getPort() > 0 && (port == 0 || address.getPort() == port))
                .collect(Collectors.toList());
        if (matches.size() != 1) {
            throw new IllegalArgumentException(port == 0
                    ? "This proxy needs one TCP game listener or a listener-port in config.properties"
                    : "listener-port must match exactly one TCP game listener");
        }
        return matches.get(0);
    }

    @Override
    public void onDisable() {
        if (worker != null) {
            worker.stop();
        }
    }
}
