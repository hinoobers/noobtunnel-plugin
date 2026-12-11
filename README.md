# noobtunnel for Minecraft

Runs the [noobtunnel agent](https://github.com/hinoobers/noobtunnel-agent) on your Paper, Spigot, or Folia server or your Velocity, BungeeCord, or Waterfall proxy.
On startup, it downloads a matching agent release for your operating system, see more info about it [here](https://github.com/hinoobers/noobtunnel-agent)

## How to use

1. Put the [plugin JAR](https://noobtunnel.top/download/noobtunnel-minecraft.jar) in the `plugins/` folder of the server or proxy players connect to, then start it.
2. Open the claim link from the server console and sign in or create an account. If you use Geyser or Simple Voice Chat, select **Also publish Minecraft Bedrock** or **Also publish Simple Voice Chat**, then select **Claim server**.
3. Copy the join address for your edition from the claim page or the server console. For voice chat, copy the separate UDP address into `voice_host` in your Simple Voice Chat configuration and restart the server or proxy.

On BungeeCord or Waterfall with multiple TCP listeners, set `listener-port` in `plugins/Noobtunnel/config.properties` to the port players should join.
