package top.noobtunnel.minecraft;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Properties;
import java.util.function.Consumer;

final class VoiceChatSupport {
    static final String PLUGIN_ID = "voicechat";

    final String bind;
    final int port;
    private final Path configPath;

    private VoiceChatSupport(String bind, int port, Path configPath) {
        this.bind = bind;
        this.port = port;
        this.configPath = configPath;
    }

    static VoiceChatSupport detect(Path directory, boolean proxy, String gameBind, int gamePort,
                                   Consumer<String> info, Consumer<String> warning) {
        String configName = proxy ? "voicechat-proxy.properties" : "voicechat-server.properties";
        Path configPath = directory.resolve(configName);
        Properties config = new Properties();
        try (InputStream input = Files.newInputStream(configPath)) {
            config.load(input);
            int port = Integer.parseInt(config.getProperty("port", proxy ? "-1" : "24454").trim());
            if (port == -1) {
                port = gamePort;
            }
            if (port < 1 || port > 65535) {
                warning.accept("Simple Voice Chat detected. No valid UDP port found in " + configName + ".");
                return null;
            }
            String bind = config.getProperty("bind_address", "").trim();
            if (bind.isEmpty()) {
                bind = gameBind;
            }
            if (bind == null) {
                warning.accept("Simple Voice Chat detected. UDP port " + port + " is configured, but the inherited bind address is unavailable.");
                return null;
            }
            String location = bind.isEmpty() || bind.equals("*") ? "all interfaces" : bind;
            info.accept("Simple Voice Chat detected. Configured for UDP port " + port + " on " + location + ".");
            return new VoiceChatSupport(bind, port, configPath);
        } catch (IOException | IllegalArgumentException e) {
            warning.accept("Simple Voice Chat detected. Could not read its UDP settings from " + configName + ".");
            return null;
        }
    }

    boolean savePublicAddress(String address) throws IOException {
        URI endpoint = URI.create("udp://" + address);
        if (endpoint.getHost() == null || endpoint.getPort() < 1 || endpoint.getPort() > 65535 ||
                endpoint.getRawUserInfo() != null || !endpoint.getRawPath().isEmpty() ||
                endpoint.getRawQuery() != null || endpoint.getRawFragment() != null) {
            throw new IllegalArgumentException("Invalid Simple Voice Chat public address");
        }
        Path path = configPath.toRealPath();
        byte[] before = Files.readAllBytes(path);
        String text = new String(before, StandardCharsets.ISO_8859_1);
        Properties properties = new Properties();
        properties.load(new StringReader(text));
        if (address.equals(properties.getProperty("voice_host"))) {
            return false;
        }
        String updated = replaceVoiceHost(text, address);
        Path staged = Files.createTempFile(path.getParent(), ".noobtunnel-voicechat-", ".properties");
        try {
            Files.copy(path, staged, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            Files.write(staged, updated.getBytes(StandardCharsets.ISO_8859_1));
            if (!Arrays.equals(before, Files.readAllBytes(path))) {
                throw new IOException("Simple Voice Chat configuration changed while Noobtunnel was saving it");
            }
            try {
                Files.move(staged, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(staged, path, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private static String replaceVoiceHost(String text, String address) throws IOException {
        int start = -1;
        int end = -1;
        for (int position = 0; position < text.length();) {
            int record = position;
            int contentEnd = lineEnd(text, position);
            position = nextLine(text, contentEnd);
            String firstLine = text.substring(record, contentEnd).trim();
            if (firstLine.isEmpty() || firstLine.startsWith("#") || firstLine.startsWith("!")) {
                continue;
            }
            while (position < text.length() && continues(text, contentEnd)) {
                contentEnd = lineEnd(text, position);
                position = nextLine(text, contentEnd);
            }
            Properties property = new Properties();
            property.load(new StringReader(text.substring(record, position)));
            if (property.containsKey("voice_host")) {
                start = record;
                end = contentEnd;
            }
        }
        String setting = "voice_host=" + address;
        if (start >= 0) {
            return text.substring(0, start) + setting + text.substring(end);
        }
        int firstEnd = lineEnd(text, 0);
        String newline = firstEnd == text.length() ? "\n" : text.substring(firstEnd, nextLine(text, firstEnd));
        if (text.isEmpty()) {
            return setting + newline;
        }
        String separator = text.endsWith("\n") || text.endsWith("\r") ? newline : newline + newline;
        return text + separator + setting + newline;
    }

    private static int lineEnd(String text, int position) {
        while (position < text.length() && text.charAt(position) != '\n' && text.charAt(position) != '\r') {
            position++;
        }
        return position;
    }

    private static int nextLine(String text, int end) {
        if (end == text.length()) {
            return end;
        }
        return end + (text.startsWith("\r\n", end) ? 2 : 1);
    }

    private static boolean continues(String text, int end) {
        int start = end;
        while (start > 0 && text.charAt(start - 1) == '\\') {
            start--;
        }
        return (end - start) % 2 == 1;
    }
}
