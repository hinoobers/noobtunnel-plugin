package top.noobtunnel.minecraft;

import java.lang.reflect.Method;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class BedrockSupport {
    final boolean geyser;
    final boolean floodgate;
    final String address;
    final int port;
    final int signalingPort;
    final boolean nethernet;

    private BedrockSupport(boolean geyser, boolean floodgate, String address, int port, int signalingPort, boolean nethernet) {
        this.geyser = geyser;
        this.floodgate = floodgate;
        this.address = address;
        this.port = port;
        this.signalingPort = signalingPort;
        this.nethernet = nethernet;
    }

    static BedrockSupport detect(ClassLoader geyser, boolean floodgate, int javaPort,
            Consumer<String> info, BiConsumer<String, Throwable> debug) {
        if (floodgate) {
            info.accept("Floodgate detected.");
        }
        if (geyser == null) {
            return new BedrockSupport(false, floodgate, "", 0, 0, false);
        }
        try {
            Class<?> apiClass = Class.forName("org.geysermc.geyser.api.GeyserApi", false, geyser);
            Method bedrockListener = apiClass.getMethod("bedrockListener");
            Object listener = bedrockListener.invoke(apiClass.getMethod("api").invoke(null));
            Class<?> listenerClass = bedrockListener.getReturnType();
            String address = (String) listenerClass.getMethod("address").invoke(listener);
            int port = (int) listenerClass.getMethod("port").invoke(listener);
            if (address != null && !address.trim().isEmpty() && port > 0 && port <= 65535) {
                BedrockSupport detected = readBedrockTransport(geyser, listener, floodgate, address, port, javaPort);
                info.accept("Geyser detected. Local Bedrock listener uses UDP port " + detected.port + ".");
                if (detected.signalingPort > 0) {
                    info.accept("Geyser NetherNet signaling uses TCP port " + detected.signalingPort + ".");
                }
                return detected;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            debug.accept("Could not read the public Geyser listener API", e);
        }
        info.accept("Geyser detected. Its Bedrock listener is unavailable.");
        return new BedrockSupport(true, floodgate, "", 0, 0, false);
    }

    private static BedrockSupport readBedrockTransport(ClassLoader geyser, Object listener, boolean floodgate, String address, int port, int javaPort)
            throws ReflectiveOperationException {
        Class<?> bedrockConfig;
        try {
            bedrockConfig = Class.forName("org.geysermc.geyser.configuration.GeyserConfig$BedrockConfig", false,
                    geyser);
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
}
