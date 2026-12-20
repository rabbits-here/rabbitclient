# Rabbit Client integration status

## Bedrock feature entries

Rabbit Client's existing Mod Menu now includes exactly three Bedrock content integrations and one separate Discord status entry. The Bedrock rows are informational capability cards, not fake native toggles. Tapping a card opens the existing CurseForge search/install flow and preselects the detected Minecraft version when available. Minecraft remains responsible for enabling and running the imported content.

### Spatial GUI — Available

[Spatial UI - Immersive GUI](https://www.curseforge.com/minecraft-bedrock/addons/spatial-ui-immersive-gui) is a Bedrock add-on whose listing describes redesigned inventory, chest, furnace, and other interface interactions. Rabbit Client does not bundle or copy its files because the listing does not provide a clear license grant in the fetched metadata. Users can find and install the published Bedrock artifact through CurseForge, then enable it through Minecraft content management.

### Apple Skin — Available with limitations

[AppleSkin - Bedrock Port](https://www.curseforge.com/minecraft-bedrock/addons/appleskin-bedrock-port) provides a saturation bar and food restoration information for vanilla and custom food. Its author explicitly notes that it is not a complete Java-port because Bedrock JSON UI cannot provide the full exhaustion and restored-health behavior, and that it is incompatible with add-ons that use titles. Rabbit Client links to the published artifact instead of reusing its code or assets; the listing does not grant permission to copy the implementation.

### Rabbit Replay — Studio and editor available, native engine blocked

The old informational "Bedrock Replay" row was removed in `f008dc7` and its README text was stale. It is replaced by a real tool entry, **Rabbit Replay** (Mod Menu → Tools). The module opens **Rabbit Replay Studio**, which has:

- a local replay library for `.rbr` (Rabbit format) and opaque `.flrreplay` import, duplicate-safe import, safe delete and crash recovery of `.rbr.partial` files;
- a real camera path editor (keyframes, linear/smoothstep easing, shortest-angle yaw, FOV, preview, undo/redo, separate JSON projects);
- honest engine status: in-game recording, playback and camera injection report `UNAVAILABLE` because no verified native hook exists in this repository.

The `.rbr` format, recorder storage, deterministic seek transport and camera math are implemented and unit-tested. See [docs/replay/README.md](docs/replay/README.md) and [docs/replay/FEASIBILITY.md](docs/replay/FEASIBILITY.md).

[ReplayCraft](https://github.com/darkblockgaming/ReplayCraft) is a separate Bedrock add-on (GPL-3.0) that records and replays inside Minecraft with the Script API. Rabbit Client does not bundle or copy it; users can still install it through the existing content import / CurseForge flow and must match its Minecraft version target.

## Discord Rich Presence

The Mod Menu includes a non-toggle **Discord Rich Presence — In Development** entry. It opens the official setup guide rather than pretending RPC is active.

Discord's [Social SDK overview](https://docs.discord.com/developers/discord-social-sdk/overview) and [Rich Presence guide](https://docs.discord.com/developers/discord-social-sdk/development-guides/setting-rich-presence) confirm that Android Rich Presence is supported. The official direct-RPC path still requires a Discord application ID, the Social SDK package/native artifacts, and the Android setup/redirect configuration. The repository currently does not contain an authorized Discord Social SDK artifact or a Rabbit-owned Discord Application ID, so enabling a toggle now would be non-functional. The SDK should be added only after those project-owned inputs are supplied.

## Boundaries

No Java/Fabric/Forge `.jar` files are loaded into the Bedrock APK. No protected Minecraft files are modified, and Microsoft authentication, licensing, and server restrictions are not bypassed. The three Bedrock rows are the only requested LeviPack-style capabilities exposed in the Mod Menu; no unverified bundle was imported.
