package top.noobtunnel.minecraft;

import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

public final class NoobtunnelPlugin extends JavaPlugin {
    private Process worker;
    private boolean stopping;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        synchronized (this) {
            stopping = false;
        }
        scheduleStartup(() -> {
            int port = getServer().getPort();
            String bind = Objects.toString(getServer().getIp(), "");
            String controller = getConfig().getString("controller", "https://noobtunnel.top");
            String name = getConfig().getString("server-name", "Minecraft server");
            BedrockSupport bedrock = detectBedrock(port);
            Thread supervisor = new Thread(() -> launch(controller, name, bind, port, bedrock), "noobtunnel-worker");
            supervisor.setDaemon(true);
            supervisor.start();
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

    private static final class BedrockSupport {
        private final boolean geyser;
        private final boolean floodgate;
        private final String address;
        private final int port;
        private final int signalingPort;
        private final boolean nethernet;

        private BedrockSupport(boolean geyser, boolean floodgate, String address, int port, int signalingPort, boolean nethernet) {
            this.geyser = geyser;
            this.floodgate = floodgate;
            this.address = address;
            this.port = port;
            this.signalingPort = signalingPort;
            this.nethernet = nethernet;
        }
    }

    private BedrockSupport detectBedrock(int javaPort) {
        PluginManager plugins = getServer().getPluginManager();
        Plugin geyser = plugins.getPlugin("Geyser-Spigot");
        boolean floodgate = plugins.isPluginEnabled("floodgate");
        if (floodgate) {
            getLogger().info("Floodgate detected.");
        }
        if (geyser == null || !geyser.isEnabled()) {
            return new BedrockSupport(false, floodgate, "", 0, 0, false);
        }
        try {
            Class<?> apiClass = Class.forName("org.geysermc.geyser.api.GeyserApi", false, geyser.getClass().getClassLoader());
            Method bedrockListener = apiClass.getMethod("bedrockListener");
            Object listener = bedrockListener.invoke(apiClass.getMethod("api").invoke(null));
            Class<?> listenerClass = bedrockListener.getReturnType();
            String address = (String) listenerClass.getMethod("address").invoke(listener);
            int port = (int) listenerClass.getMethod("port").invoke(listener);
            if (address != null && !address.trim().isEmpty() && port > 0 && port <= 65535) {
                BedrockSupport detected = readBedrockTransport(geyser, listener, floodgate, address, port, javaPort);
                getLogger().info("Geyser detected. Local Bedrock listener uses UDP port " + detected.port + ".");
                if (detected.signalingPort > 0) {
                    getLogger().info("Geyser NetherNet signaling uses TCP port " + detected.signalingPort + ".");
                }
                return detected;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            getLogger().log(Level.FINE, "Could not read the public Geyser listener API", e);
        }
        getLogger().info("Geyser detected. Its Bedrock listener is unavailable.");
        return new BedrockSupport(true, floodgate, "", 0, 0, false);
    }

    private BedrockSupport readBedrockTransport(Plugin geyser, Object listener, boolean floodgate, String address, int port, int javaPort)
            throws ReflectiveOperationException {
        Class<?> bedrockConfig;
        try {
            bedrockConfig = Class.forName("org.geysermc.geyser.configuration.GeyserConfig$BedrockConfig", false,
                    geyser.getClass().getClassLoader());
        } catch (ClassNotFoundException e) {
            return new BedrockSupport(true, floodgate, address, port, 0, false);
        }
        Method webrtcMethod;
        try {
            webrtcMethod = bedrockConfig.getMethod("webrtcPort");
        } catch (NoSuchMethodException e) {
            return new BedrockSupport(true, floodgate, address, port, 0, false);
        }
        int webrtc = (int) webrtcMethod.invoke(listener);
        Method signalingMethod = bedrockConfig.getMethod("signaling");
        Object config = signalingMethod.invoke(listener);
        Class<?> signalingClass = signalingMethod.getReturnType();
        Method modeMethod = signalingClass.getMethod("mode");
        Object mode = modeMethod.invoke(config);
        boolean builtin = (boolean) modeMethod.getReturnType().getMethod("builtin").invoke(mode);
        int signaling = builtin ? (int) signalingClass.getMethod("port").invoke(config) : 0;
        if (signaling == javaPort) {
            // Geyser falls back to external signaling when Java owns the TCP port.
            signaling = 0;
        }
        return new BedrockSupport(true, floodgate, address, webrtc == 0 ? port : webrtc, signaling, true);
    }

    private void launch(String controller, String name, String bind, int port, BedrockSupport bedrock) {
        try {
            Path directory = getDataFolder().toPath().toAbsolutePath();
            Path binary = prepareWorker(directory, controller);
            Process process;
            synchronized (this) {
                if (stopping) {
                    return;
                }
                process = new ProcessBuilder(binary.toString(), "--data-dir", directory.toString(),
                        "--controller", controller, "--name", name, "--bind=" + bind, "--port", Integer.toString(port),
                        "--geyser=" + bedrock.geyser, "--floodgate=" + bedrock.floodgate,
                        "--bedrock-bind=" + bedrock.address, "--bedrock-port", Integer.toString(bedrock.port),
                        "--bedrock-signaling-port", Integer.toString(bedrock.signalingPort), "--nethernet=" + bedrock.nethernet)
                        .redirectErrorStream(true).start();
                worker = process;
            }
            try (BufferedReader output = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = output.readLine()) != null) {
                    getLogger().info(line);
                }
            }
            int exit = process.waitFor();
            synchronized (this) {
                if (worker == process) {
                    worker = null;
                    if (!stopping && exit != 0) {
                        getLogger().warning("The noobtunnel tunnel stopped. Check the preceding log messages.");
                    }
                }
            }
        } catch (IOException e) {
            synchronized (this) {
                if (!stopping) {
                    getLogger().warning("Could not run the noobtunnel worker: " + e.getMessage());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Path prepareWorker(Path directory, String controller) throws IOException {
        String osName = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String os;
        if (osName.startsWith("windows")) {
            os = "windows";
        } else if (osName.startsWith("linux")) {
            os = "linux";
        } else if (osName.startsWith("mac") || osName.startsWith("darwin")) {
            os = "darwin";
        } else {
            throw new IOException("Unsupported operating system: " + osName);
        }
        String machine = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        String arch;
        if (machine.equals("amd64") || machine.equals("x86_64")) {
            arch = "amd64";
        } else if (machine.equals("aarch64") || machine.equals("arm64")) {
            arch = "arm64";
        } else {
            throw new IOException("Unsupported CPU architecture: " + machine);
        }
        String platform = os + "-" + arch;
        String suffix = os.equals("windows") ? ".exe" : "";
        Properties manifest = new Properties();
        try (InputStream input = getResource("minecraft-workers.properties")) {
            if (input == null) {
                throw new IOException("Missing Minecraft worker manifest");
            }
            manifest.load(input);
        }
        String expected = manifest.getProperty(platform + ".sha256");
        if (expected == null || !expected.matches("[0-9a-f]{64}")) {
            throw new IOException("This plugin does not support " + platform);
        }
        long size = Long.parseLong(manifest.getProperty(platform + ".size"));
        Path binary = directory.resolve("noobtunnel-" + platform + suffix);
        if (!Files.isRegularFile(binary) || Files.size(binary) != size || !expected.equals(sha256(binary))) {
            URL origin = new URL(controller);
            if (!"https".equals(origin.getProtocol()) || origin.getHost().isEmpty() || origin.getUserInfo() != null) {
                throw new IOException("Minecraft worker downloads require an HTTPS controller origin");
            }
            String asset = "noobtunnel_minecraft-" + platform + "-" + expected + suffix;
            getLogger().info("Downloading the noobtunnel worker for " + platform + ".");
            downloadWorker(new URL(origin, "/download/" + asset), binary, size, expected);
        }
        if (!os.equals("windows") && !Files.isExecutable(binary) && !binary.toFile().setExecutable(true, true)) {
            throw new IOException("Could not make the worker executable");
        }
        return binary;
    }

    private static void downloadWorker(URL url, Path binary, long size, String expected) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);
        connection.setInstanceFollowRedirects(false);
        Path temporary = Files.createTempFile(binary.getParent(), ".noobtunnel-", ".tmp");
        try {
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("Worker download returned HTTP " + status);
            }
            try (InputStream input = connection.getInputStream();
                    OutputStream output = Files.newOutputStream(temporary)) {
                byte[] buffer = new byte[16384];
                long received = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    received += count;
                    if (received > size) {
                        throw new IOException("Minecraft worker download exceeded the expected size");
                    }
                    output.write(buffer, 0, count);
                }
                if (received != size) {
                    throw new IOException("Incomplete Minecraft worker download");
                }
            }
            if (!expected.equals(sha256(temporary))) {
                throw new IOException("Minecraft worker download failed SHA-256 verification");
            }
            try {
                Files.move(temporary, binary, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, binary, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            connection.disconnect();
            Files.deleteIfExists(temporary);
        }
    }

    private static String sha256(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is unavailable", e);
        }
        try (DigestInputStream input = new DigestInputStream(Files.newInputStream(file), digest)) {
            byte[] buffer = new byte[16384];
            while (input.read(buffer) != -1) {
                // DigestInputStream hashes the bytes as they are read.
            }
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte value : digest.digest()) {
            hex.append(Character.forDigit((value & 0xff) >>> 4, 16));
            hex.append(Character.forDigit(value & 0x0f, 16));
        }
        return hex.toString();
    }

    @Override
    public void onDisable() {
        Process process;
        synchronized (this) {
            stopping = true;
            process = worker;
            worker = null;
        }
        if (process == null) {
            return;
        }
        try {
            process.getOutputStream().close();
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(1, TimeUnit.SECONDS);
            }
        } catch (IOException e) {
            process.destroyForcibly();
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
