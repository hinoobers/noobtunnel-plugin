# noobtunnel for Minecraft

Runs the [noobtunnel agent](https://github.com/hinoobers/noobtunnel-agent) on your Paper, Spigot, or Folia server or your Velocity, BungeeCord, or Waterfall proxy.
On startup, the plugin downloads a Minecraft-specific worker for your operating system and CPU. It checks the file size and SHA-256 against the values in the JAR before running it. The verified worker is reused on later starts.

To upgrade, stop the server or proxy, replace the old plugin JAR, and start it again. Keep the existing Noobtunnel data directory so the worker can reconnect with its saved enrollment.

## How to use

1. Put the [plugin JAR](https://noobtunnel.top/download/noobtunnel-minecraft.jar) in the `plugins/` folder of the server or proxy players connect to, then start it.
2. Open the claim link from the server console and sign in or create an account. If you use Geyser or Simple Voice Chat, select **Also publish Minecraft Bedrock** or **Also publish Simple Voice Chat**, then select **Claim server**.
3. Copy the join address for your edition from the claim page or the server console. The plugin saves the published voice address in `voice_host` when it can. If the console asks for manual setup, enter the separate UDP address in your Simple Voice Chat configuration. Restart the server or proxy to apply the change.

On BungeeCord or Waterfall with multiple TCP listeners, set `listener-port` in `plugins/Noobtunnel/config.properties` to the port players should join.
