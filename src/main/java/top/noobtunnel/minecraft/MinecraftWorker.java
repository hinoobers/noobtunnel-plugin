package top.noobtunnel.minecraft;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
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
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class MinecraftWorker {
    // The verified native worker reports this address only for an approved voice resource.
    private static final String VOICE_ADDRESS = "Simple Voice Chat public address: ";
    private static final String VOICE_MANUAL_SETUP = "In Simple Voice Chat, set voice_host=";
    private final Path directory;
    private final Consumer<String> info;
    private final Consumer<String> warning;
    private Process worker;
    private boolean started;
    private boolean stopping;

    MinecraftWorker(Path directory, Consumer<String> info, Consumer<String> warning) {
        this.directory = directory.toAbsolutePath();
        this.info = info;
        this.warning = warning;
    }

    synchronized void start(String controller, String name, String bind, int port, BedrockSupport bedrock,
                            VoiceChatSupport voice) {
        if (started || stopping) {
            return;
        }
        started = true;
        Thread supervisor = new Thread(() -> launch(controller, name, bind, port, bedrock, voice), "noobtunnel-worker");
        supervisor.setDaemon(true);
        supervisor.start();
    }

    private void launch(String controller, String name, String bind, int port, BedrockSupport bedrock,
                        VoiceChatSupport voice) {
        try {
            Files.createDirectories(directory);
            Path binary = prepareWorker(directory, controller);
            Process process;
            synchronized (this) {
                if (stopping) {
                    return;
                }
                ProcessBuilder command = new ProcessBuilder(binary.toString(), "--data-dir", directory.toString(),
                        "--controller", controller, "--name", name, "--bind=" + bind, "--port", Integer.toString(port),
                        "--geyser=" + bedrock.geyser, "--floodgate=" + bedrock.floodgate,
                        "--bedrock-bind=" + bedrock.address, "--bedrock-port", Integer.toString(bedrock.port),
                        "--bedrock-signaling-port", Integer.toString(bedrock.signalingPort), "--nethernet=" + bedrock.nethernet);
                if (voice != null) {
                    command.command().add("--voice-chat-bind=" + voice.bind);
                    command.command().add("--voice-chat-port=" + voice.port);
                }
                process = command.redirectErrorStream(true).start();
                worker = process;
            }
            try (BufferedReader output = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                boolean voiceConfigured = false;
                while ((line = output.readLine()) != null) {
                    if (voiceConfigured && line.startsWith(VOICE_MANUAL_SETUP)) {
                        continue;
                    }
                    info.accept(line);
                    if (voice != null && line.startsWith(VOICE_ADDRESS)) {
                        voiceConfigured = configureVoiceChat(voice, line.substring(VOICE_ADDRESS.length()));
                    }
                }
            }
            int exit = process.waitFor();
            synchronized (this) {
                if (worker == process) {
                    worker = null;
                    if (!stopping && exit != 0) {
                        warning.accept("The noobtunnel tunnel stopped. Check the preceding log messages.");
                    }
                }
            }
        } catch (IOException e) {
            synchronized (this) {
                if (!stopping) {
                    warning.accept("Could not run the noobtunnel worker: " + e.getMessage());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean configureVoiceChat(VoiceChatSupport voice, String address) {
        try {
            if (voice.savePublicAddress(address)) {
                info.accept("Saved the public address in Simple Voice Chat. Restart the server or proxy to apply it.");
            }
            return true;
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            warning.accept("Could not save the Simple Voice Chat public address automatically: " + e.getMessage());
            return false;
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
        try (InputStream input = MinecraftWorker.class.getResourceAsStream("/minecraft-workers.properties")) {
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
            info.accept("Downloading the noobtunnel worker for " + platform + ".");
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

    void stop() {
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
