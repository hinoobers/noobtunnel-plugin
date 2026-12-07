package top.noobtunnel.minecraft;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

final class ProxyPluginConfig {
    private ProxyPluginConfig() {
    }

    static Properties load(Path directory, String resource) throws IOException {
        Files.createDirectories(directory);
        Path config = directory.resolve("config.properties");
        if (Files.notExists(config)) {
            try (InputStream defaults = ProxyPluginConfig.class.getResourceAsStream(resource)) {
                if (defaults == null) {
                    throw new IOException("Missing default Noobtunnel configuration " + resource);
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
}
