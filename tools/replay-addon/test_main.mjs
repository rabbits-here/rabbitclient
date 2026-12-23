// Node runtime test for the real Bedrock add-on script (scripts/main.js).
// It loads the real main.js with an ESM loader hook that maps "@minecraft/server"
// to test/mock_minecraft_server.mjs (shapes follow @minecraft/server 1.17.0).
// Run: node tools/replay-addon/test_main.mjs
//
// This test harness runs Node, not Minecraft. It does not replace a device test.
import assert from "node:assert/strict";
import { registerHooks } from "node:module";

const MOCK_URL = new URL("./test/mock_minecraft_server.mjs", import.meta.url).href;

registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier === "@minecraft/server") {
      return { url: MOCK_URL, shortCircuit: true };
    }
    return nextResolve(specifier, context);
  },
});

const {
  world,
  mock,
  createPlayer,
  createEntity,
  breakBlockEvent,
  placeBlockEvent,
  entitySpawnEvent,
  entityRemoveEvent,
  entityHurtEvent,
  playerLeaveEvent,
  weatherChangeEvent,
} = await import("./test/mock_minecraft_server.mjs");
const Trace = await import("./rabbit_replay_bp/scripts/trace.js");

let loadCounter = 0;

async function loadAddon(options = {}) {
  mock.reset({
    keepStorage: !!options.keepStorage,
    keepPlayers: !!options.keepPlayers,
    currentTick: options.currentTick || 0,
    timeOfDay: options.timeOfDay,
    day: options.day,
  });
  if (options.storage) mock.seedStorage(options.storage);
  if (options.players) mock.setPlayers(options.players);
  if (options.setup) options.setup();
  loadCounter += 1;
  return import("./rabbit_replay_bp/scripts/main.js?case=" + loadCounter);
}

function runCommand(name) {
  const handled = mock.emitScriptEvent("rbr:" + name);
  assert.equal(handled, true, "scriptEventReceive signal is unavailable");
}

function runCommandMessage(name, message) {
  const handled = mock.emitScriptEvent("rbr:" + name, message);
  assert.equal(handled, true, "scriptEventReceive signal is unavailable");
}

function lastMessage() {
  const messages = mock.messages;
  return messages[messages.length - 1];
}

function traceChatLines() {
  return mock.messages.filter((line) => line.startsWith("RBR|") || line.startsWith("RBR+|"));
}

function storedText() {
  const count = world.getDynamicProperty("rbr:count");
  let text = "";
  for (let i = 0; i < count; i++) text += world.getDynamicProperty("rbr:c" + i);
  return text;
}

const tests = [];
function test(name, fn) {
  tests.push({ name, fn });
}

// ------------------------------------------------------------------ lifecycle

test("recorder lifecycle: start, sample, events, stop, save, restore, export, clear", async () => {
  const alice = createPlayer({
    name: "Alice",
    id: "player-alice",
    location: { x: 0, y: 64, z: 0 },
    rotation: { x: 10, y: 20 },
    velocity: { x: 0, y: 0, z: 0 },
    selectedSlotIndex: 1,
    dimension: "minecraft:overworld",
  });
  await loadAddon({ players: [alice], currentTick: 1000, timeOfDay: 1000 });
  assert.deepEqual(mock.messages, []);
  assert.equal(mock.activeRunIds().length, 0);

  runCommand("start");
  assert.match(lastMessage(), /Recording started for Alice\. Sample every 2 ticks, max 6000 events\./);
  const startedRuns = mock.activeIntervals();
  assert.deepEqual(startedRuns.map((run) => run.interval).sort((a, b) => a - b), [2, 4, 20]);
  assert.equal(mock.activeRunIds().length, 3);

  // Move the player before the first timed sample (tick 2); tick 0 was sampled at start.
  alice.location.x = 10.5;
  alice.location.y = 64;
  alice.location.z = -3.25;
  alice._rotation.x = -15;
  alice._rotation.y = 90;
  alice._velocity.x = 0.1;
  alice._velocity.y = -0.2;
  alice._velocity.z = 0.3;
  alice.selectedSlotIndex = 4;
  mock.advance(2);
  mock.setTimeOfDay(6000);
  mock.advance(18);

  // Tick 20 (relative t=20). Game events at this tick.
  mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(alice, "minecraft:stone", { x: 11, y: 63, z: -3 }));
  mock.emitAfterEvent("playerPlaceBlock", placeBlockEvent(alice, "minecraft:oak_planks", { x: 11, y: 64, z: -3 }));

  // Far and player entities must be ignored.
  mock.emitAfterEvent("entitySpawn", entitySpawnEvent(createEntity({
    id: "e-far", typeId: "minecraft:zombie", location: { x: 200, y: 64, z: 0 },
  })));
  mock.emitAfterEvent("entitySpawn", entitySpawnEvent(createEntity({
    id: "p-2", typeId: "minecraft:player", location: { x: 1, y: 64, z: 0 },
  })));
  const zombie = createEntity({ id: "e-1", typeId: "minecraft:zombie", location: { x: 12, y: 64, z: -3 } });
  mock.emitAfterEvent("entitySpawn", entitySpawnEvent(zombie));

  mock.emitAfterEvent("entityHurt", entityHurtEvent(createEntity({
    id: "e-far-hurt", typeId: "minecraft:cow", location: { x: 300, y: 64, z: 0 },
  }), 3, "entityAttack"));
  mock.emitAfterEvent("entityHurt", entityHurtEvent(createEntity({
    id: "p-3", typeId: "minecraft:player", location: { x: 2, y: 64, z: 0 },
  }), 2, "entityAttack"));
  mock.emitAfterEvent("entityHurt", entityHurtEvent(zombie, 4, "entityAttack"));

  // Official entityRemove shape: no location.
  mock.emitAfterEvent("entityRemove", entityRemoveEvent(createEntity({ id: "p-4", typeId: "minecraft:player" })));
  mock.emitAfterEvent("entityRemove", entityRemoveEvent(zombie));

  runCommand("stop");
  assert.match(lastMessage(), /Recording stopped: 19 events, \d+ chars\./);
  assert.equal(mock.activeRunIds().length, 0);
  assert.deepEqual(mock.clearedRunIds().sort((a, b) => a - b), startedRuns.map((run) => run.id).sort((a, b) => a - b));

  // Saved trace in world dynamic properties.
  assert.equal(world.getDynamicProperty("rbr:count"), 1);
  const savedText = world.getDynamicProperty("rbr:c0");
  assert.equal(typeof savedText, "string");
  assert.ok(savedText.length <= Trace.PERSIST_CHUNK_SIZE);
  const stored = Trace.parseTraceText(savedText);
  assert.equal(stored.header.format, "RBRTRACE1");
  assert.equal(stored.header.player, "Alice");
  assert.equal(stored.header.dimension, "minecraft:overworld");
  assert.ok(stored.header.recordedAtMs > 0);
  assert.equal(stored.events.length, 19);

  assert.deepEqual(stored.events[0], { t: 0, k: "note", note: "recording_started" });

  const playerEvents = stored.events.filter((event) => event.k === "player");
  assert.equal(playerEvents.length, 11);
  assert.deepEqual(playerEvents.map((event) => event.t), [0, 2, 4, 6, 8, 10, 12, 14, 16, 18, 20]);
  assert.equal(playerEvents[0].x, 0);
  const moved = playerEvents.find((event) => event.t === 2);
  assert.deepEqual(
    {
      x: moved.x, y: moved.y, z: moved.z, yaw: moved.yaw, pitch: moved.pitch,
      vx: moved.vx, vy: moved.vy, vz: moved.vz, slot: moved.slot, dim: moved.dim,
    },
    {
      x: 10.5, y: 64, z: -3.25, yaw: 90, pitch: -15,
      vx: 0.1, vy: -0.2, vz: 0.3, slot: 4, dim: "minecraft:overworld",
    },
  );

  const worldEvents = stored.events.filter((event) => event.k === "world");
  assert.equal(worldEvents.length, 1);
  assert.deepEqual(worldEvents[0], { t: 20, k: "world", timeOfDay: 6000, dim: "minecraft:overworld", day: 0 });

  const breakEvents = stored.events.filter((event) => event.k === "break");
  assert.equal(breakEvents.length, 1);
  assert.deepEqual(breakEvents[0], {
    t: 20, k: "break", block: "minecraft:stone", x: 11, y: 63, z: -3,
    dim: "minecraft:overworld", player: "Alice",
  });

  const placeEvents = stored.events.filter((event) => event.k === "place");
  assert.equal(placeEvents.length, 1);
  assert.deepEqual(placeEvents[0], {
    t: 20, k: "place", block: "minecraft:oak_planks", x: 11, y: 64, z: -3,
    dim: "minecraft:overworld", player: "Alice",
  });

  const spawnEvents = stored.events.filter((event) => event.k === "entity_spawn");
  assert.equal(spawnEvents.length, 1);
  assert.deepEqual(spawnEvents[0], {
    t: 20, k: "entity_spawn", id: "e-1", type: "minecraft:zombie",
    x: 12, y: 64, z: -3, dim: "minecraft:overworld",
  });

  const hurtEvents = stored.events.filter((event) => event.k === "entity_hurt");
  assert.equal(hurtEvents.length, 1);
  assert.deepEqual(hurtEvents[0], {
    t: 20, k: "entity_hurt", id: "e-1", type: "minecraft:zombie",
    damage: 4, cause: "entityAttack", dim: "minecraft:overworld",
  });

  const removeEvents = stored.events.filter((event) => event.k === "entity_remove");
  assert.equal(removeEvents.length, 1);
  assert.deepEqual(removeEvents[0], {
    t: 20, k: "entity_remove", id: "e-1", type: "minecraft:zombie", dim: "minecraft:overworld",
  });

  assert.deepEqual(stored.events[stored.events.length - 1], {
    t: 20, k: "note", note: "recording_stopped",
  });

  // Export from memory as RBR| / RBR+| chat lines.
  runCommand("export");
  const chatLines = traceChatLines();
  assert.ok(chatLines.length > 1);
  assert.ok(chatLines.some((line) => line.startsWith("RBR+|")));
  assert.ok(chatLines.every((line) => line.indexOf("\n") < 0));
  assert.equal(chatLines[chatLines.length - 1], "RBR|END");
  assert.equal(Trace.joinExportLines(chatLines), savedText);
  assert.match(lastMessage(), /Export sent: 19 events in \d+ chat chunks \(\d+ RBR\| lines, \d+ RBR\+\| lines, followed by RBR\|END\)\. Copy every line that starts with RBR\| or RBR\+\|/);
  const chunkMatch = /in (\d+) chat chunks \((\d+) RBR\| lines, (\d+) RBR\+\| lines/.exec(lastMessage());
  const messageChunks = Number(chunkMatch[1]);
  const messageStarts = Number(chunkMatch[2]);
  const messageConts = Number(chunkMatch[3]);
  assert.equal(messageChunks, chatLines.length - 1, "END marker is not a chunk");
  assert.equal(messageStarts + messageConts, messageChunks);
  assert.equal(messageStarts, chatLines.filter((line) => line.startsWith("RBR|") && line !== "RBR|END").length);
  assert.equal(messageConts, chatLines.filter((line) => line.startsWith("RBR+|")).length);
  assert.deepEqual(Trace.parseTraceText(Trace.joinExportLines(chatLines)), stored);

  // World reload: restore from dynamic properties with a fresh script instance.
  await loadAddon({ keepStorage: true, keepPlayers: true, currentTick: 5000 });
  assert.deepEqual(mock.messages, []);
  assert.equal(world.getDynamicProperty("rbr:c0"), savedText);
  runCommand("status");
  assert.match(lastMessage(), /Status: idle, player Alice, events 19, chars \d+\./);
  runCommand("export");
  const restoredLines = traceChatLines();
  assert.deepEqual(restoredLines, chatLines);
  assert.equal(Trace.joinExportLines(restoredLines), savedText);
  assert.deepEqual(Trace.parseTraceText(Trace.joinExportLines(restoredLines)), stored);

  // Clear removes memory and all saved chunks.
  runCommand("clear");
  assert.match(lastMessage(), /Trace cleared\./);
  assert.equal(world.getDynamicProperty("rbr:count"), 0);
  assert.equal(world.getDynamicProperty("rbr:c0"), undefined);
  runCommand("status");
  assert.match(lastMessage(), /Status: idle, no trace in memory\./);
  runCommand("export");
  assert.match(lastMessage(), /No trace to export\. Record first with \/scriptevent rbr:start\./);
});

// ------------------------------------------------------------------ edge cases

test("start while already recording does not schedule extra intervals", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({ players: [alice] });
  runCommand("start");
  const firstRuns = mock.activeIntervals();
  assert.equal(firstRuns.length, 3);
  runCommand("start");
  assert.match(lastMessage(), /Already recording\. Use \/scriptevent rbr:stop first\./);
  assert.deepEqual(mock.activeIntervals(), firstRuns);
  assert.equal(mock.activeRunIds().length, 3);

  mock.advance(2);
  runCommand("status");
  assert.match(lastMessage(), /Status: recording, player Alice, events 3, chars \d+\./);
  runCommand("stop");
  const parsed = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  assert.equal(parsed.events.length, 4);
  assert.equal(parsed.events.filter((event) => event.k === "player").length, 2);
  assert.equal(mock.activeRunIds().length, 0);
});

test("stop while idle reports not recording and does nothing", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({ players: [alice] });
  runCommand("stop");
  assert.match(lastMessage(), /Not recording\./);
  assert.equal(mock.activeRunIds().length, 0);
  assert.equal(world.getDynamicProperty("rbr:count"), undefined);

  const messageCount = mock.messages.length;
  mock.emitAfterEvent("playerLeave", playerLeaveEvent(alice));
  assert.equal(mock.messages.length, messageCount);
  assert.equal(world.getDynamicProperty("rbr:count"), undefined);
});

test("start with no players in the world", async () => {
  await loadAddon({ players: [] });
  runCommand("start");
  assert.match(lastMessage(), /No player found\. Join the world first\./);
  assert.equal(mock.activeRunIds().length, 0);
  runCommand("status");
  assert.match(lastMessage(), /Status: idle, no trace in memory\./);
  runCommand("export");
  assert.match(lastMessage(), /No trace to export/);
});

test("owner leaving stops and saves the recording; other players leaving does not", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  const bob = createPlayer({ name: "Bob", id: "b", location: { x: 500, y: 64, z: 500 } });
  await loadAddon({ players: [alice, bob] });
  runCommand("start");
  mock.advance(2);

  mock.emitAfterEvent("playerLeave", playerLeaveEvent(bob));
  assert.equal(mock.activeRunIds().length, 3);
  assert.equal(mock.messages.some((message) => message.includes("Recording stopped")), false);

  mock.removePlayer("Alice");
  mock.emitAfterEvent("playerLeave", playerLeaveEvent(alice));
  assert.match(lastMessage(), /Recording stopped: 4 events/);
  assert.equal(mock.activeRunIds().length, 0);
  assert.equal(mock.clearedRunIds().length, 3);
  const parsed = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  assert.equal(parsed.header.player, "Alice");
  assert.equal(parsed.events.length, 4);
  assert.deepEqual(parsed.events[parsed.events.length - 1], {
    t: 2, k: "note", note: "recording_stopped",
  });
});

test("event limit stops the recording and keeps the limit note", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({ players: [alice] });
  runCommand("start");

  let emitted = 0;
  while (!mock.messages.some((message) => message.includes("Event limit reached")) && emitted < 7000) {
    mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(alice, "minecraft:stone", { x: 0, y: 63, z: 0 }));
    emitted++;
  }
  // Start adds 2 events (note + immediate sample); 5998 breaks fill 6000 slots;
  // the next break triggers the limit.
  assert.equal(emitted, 5999);
  assert.match(
    mock.messages.find((message) => message.includes("Event limit reached")),
    /Event limit reached \(6000\)\. Recording stopped\./,
  );
  assert.equal(mock.activeRunIds().length, 0);
  // 6001 events are larger than the 400,000 character save cap.
  assert.match(
    mock.messages.find((message) => message.includes("too large to save")),
    /Trace is too large to save in the world/,
  );
  assert.equal(world.getDynamicProperty("rbr:count"), undefined);

  const messageCount = mock.messages.length;
  mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(alice, "minecraft:stone", { x: 0, y: 63, z: 0 }));
  assert.equal(mock.messages.length, messageCount, "a full trace must ignore more events");

  // The in-memory trace is still exportable.
  runCommand("export");
  const lines = traceChatLines();
  assert.equal(lines[lines.length - 1], "RBR|END");
  const parsed = Trace.parseTraceText(Trace.joinExportLines(lines));
  assert.equal(parsed.events.length, 6001);
  assert.deepEqual(parsed.events[0], { t: 0, k: "note", note: "recording_started" });
  assert.deepEqual(parsed.events[parsed.events.length - 1], { t: 0, k: "note", note: "event_limit_reached" });
  assert.equal(parsed.events.filter((event) => event.note === "event_limit_reached").length, 1);
  assert.equal(parsed.events.filter((event) => event.note === "recording_stopped").length, 0);
});

test("dynamic property save failure is reported and does not crash", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({ players: [alice] });
  runCommand("start");
  mock.advance(2);
  mock.failDynamicPropertyWrites("disk full");
  runCommand("stop");
  assert.ok(mock.messages.some((message) => message.includes("Could not save trace: Error: disk full")));
  assert.match(lastMessage(), /Recording stopped: 4 events/);
  assert.equal(mock.activeRunIds().length, 0);
  assert.equal(world.getDynamicProperty("rbr:count"), undefined);
  runCommand("clear");
  assert.match(lastMessage(), /Trace cleared\./);
});

test("corrupted saved trace is handled safely and can be cleared", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });

  // 1. Bad JSON in the saved chunk.
  await loadAddon({ storage: { "rbr:count": 1, "rbr:c0": "{not json" } });
  assert.deepEqual(mock.messages, []);
  runCommand("status");
  assert.match(lastMessage(), /Status: idle, no trace in memory\./);
  runCommand("export");
  assert.match(lastMessage(), /Saved trace is corrupted and cannot be exported\. Use \/scriptevent rbr:clear to remove it\./);
  runCommand("clear");
  assert.match(lastMessage(), /Trace cleared\./);
  assert.equal(world.getDynamicProperty("rbr:count"), 0);
  assert.equal(world.getDynamicProperty("rbr:c0"), undefined);
  runCommand("export");
  assert.match(lastMessage(), /No trace to export/);

  // 2. Absurd chunk count must not hang load, clear or the next save.
  await loadAddon({
    players: [alice],
    storage: { "rbr:count": 999999999, "rbr:c0": "garbage" },
  });
  runCommand("status");
  assert.match(lastMessage(), /Status: idle, no trace in memory\./);
  runCommand("export");
  assert.match(lastMessage(), /Saved trace is corrupted/);
  runCommand("start");
  runCommand("stop");
  assert.equal(world.getDynamicProperty("rbr:count"), 1);
  assert.equal(world.getDynamicProperty("rbr:c1"), undefined);
  const replaced = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  assert.equal(replaced.events.length, 3);

  await loadAddon({ storage: { "rbr:count": 999999999, "rbr:c0": "garbage" } });
  runCommand("clear");
  assert.equal(world.getDynamicProperty("rbr:count"), 0);
  assert.equal(world.getDynamicProperty("rbr:c0"), undefined);

  // 3. Missing chunk.
  await loadAddon({
    storage: {
      "rbr:count": 2,
      "rbr:c0": JSON.stringify(Trace.createTrace({ player: "A" }).header),
    },
  });
  runCommand("export");
  assert.match(lastMessage(), /Saved trace is corrupted/);

  // 4. Non-numeric count is treated as empty.
  await loadAddon({ storage: { "rbr:count": "abc", "rbr:c0": "junk" } });
  runCommand("status");
  assert.match(lastMessage(), /Status: idle, no trace in memory\./);
  runCommand("clear");
  assert.equal(world.getDynamicProperty("rbr:count"), 0);
  assert.equal(world.getDynamicProperty("rbr:c0"), undefined);

  // 5. Valid header, bad event line.
  const header = JSON.stringify(Trace.createTrace({ player: "A" }).header);
  await loadAddon({ storage: { "rbr:count": 1, "rbr:c0": header + "\n{bad event" } });
  runCommand("export");
  assert.match(lastMessage(), /Saved trace is corrupted/);
});

test("missing or failing event signals and APIs do not break loading or recording", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({
    players: [alice],
    setup() {
      mock.setSignalMode("playerPlaceBlock", "missing");
      mock.setSignalMode("entitySpawn", "missing");
      mock.setSignalMode("entityHurt", "throws");
      mock.setSignalMode("entityRemove", "throws");
      mock.setSignalMode("playerLeave", "missing");
      mock.setTimeOfDayAvailable(false);
      mock.failPlayerMethod("getVelocity");
    },
  });
  assert.equal(mock.subscriberCount("playerPlaceBlock"), -1);
  assert.equal(mock.subscriberCount("entityHurt"), -1);
  assert.equal(mock.subscriberCount("scriptEventReceive"), 1);
  assert.equal(mock.subscriberCount("playerBreakBlock"), 1);
  assert.deepEqual(mock.messages, []);

  // getAllPlayers failure is treated as no players.
  mock.setGetAllPlayersFailure(true);
  runCommand("start");
  assert.match(lastMessage(), /No player found\. Join the world first\./);
  mock.setGetAllPlayersFailure(false);

  runCommand("start");
  assert.match(lastMessage(), /Recording started for Alice/);
  mock.advance(2);
  runCommand("status");
  assert.match(lastMessage(), /Status: recording, player Alice, events 3/);

  // getRotation failure skips one sample without stopping the recording.
  mock.failPlayerMethod("getRotation");
  mock.advance(2);
  runCommand("status");
  assert.match(lastMessage(), /Status: recording, player Alice, events 3/);
  mock.clearPlayerMethodFailure("getRotation");
  mock.advance(2);
  runCommand("status");
  assert.match(lastMessage(), /Status: recording, player Alice, events 4/);

  mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(alice, "minecraft:stone", { x: 1, y: 63, z: 1 }));
  runCommand("stop");
  assert.match(lastMessage(), /Recording stopped: 6 events/);

  const parsed = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  assert.equal(parsed.events.length, 6);
  const playerEvents = parsed.events.filter((event) => event.k === "player");
  assert.equal(playerEvents.length, 3);
  assert.ok(playerEvents.every((event) => !("vx" in event) && !("vy" in event) && !("vz" in event)));
  assert.equal(parsed.events.filter((event) => event.k === "world").length, 0);
  assert.equal(parsed.events.filter((event) => event.k === "break").length, 1);
});

test("multiple players: only the owner is sampled and recorded", async () => {
  const alice = createPlayer({ name: "Alice", id: "a", location: { x: 0, y: 64, z: 0 } });
  const bob = createPlayer({ name: "Bob", id: "b", location: { x: 500, y: 64, z: 0 } });
  await loadAddon({ players: [alice, bob] });
  runCommand("start");
  assert.match(lastMessage(), /Recording started for Alice/);

  bob.location.x = 501;
  alice.location.x = 1;
  mock.advance(2);

  mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(bob, "minecraft:dirt", { x: 501, y: 63, z: 0 }));
  mock.emitAfterEvent("playerPlaceBlock", placeBlockEvent(bob, "minecraft:dirt", { x: 501, y: 64, z: 0 }));
  mock.emitAfterEvent("entitySpawn", entitySpawnEvent(createEntity({
    id: "far-from-alice", typeId: "minecraft:cow", location: { x: 501, y: 64, z: 0 },
  })));
  mock.emitAfterEvent("entityHurt", entityHurtEvent(createEntity({
    id: "far-hurt", typeId: "minecraft:cow", location: { x: 501, y: 64, z: 0 },
  }), 1, "entityAttack"));

  mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(alice, "minecraft:stone", { x: 1, y: 63, z: 0 }));
  mock.emitAfterEvent("entitySpawn", entitySpawnEvent(createEntity({
    id: "near-alice", typeId: "minecraft:cow", location: { x: 2, y: 64, z: 0 },
  })));
  mock.emitAfterEvent("entityHurt", entityHurtEvent(createEntity({
    id: "near-hurt", typeId: "minecraft:cow", location: { x: 1, y: 64, z: 1 },
  }), 2, "entityAttack"));
  mock.emitAfterEvent("playerLeave", playerLeaveEvent(bob));
  assert.equal(mock.activeRunIds().length, 3);

  runCommand("stop");
  const parsed = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  assert.equal(parsed.header.player, "Alice");
  const playerEvents = parsed.events.filter((event) => event.k === "player");
  assert.equal(playerEvents.length, 2);
  assert.ok(playerEvents.every((event) => event.x <= 1));

  const breakEvents = parsed.events.filter((event) => event.k === "break");
  assert.equal(breakEvents.length, 1);
  assert.equal(breakEvents[0].player, "Alice");
  assert.equal(parsed.events.filter((event) => event.k === "place").length, 0);

  const spawnEvents = parsed.events.filter((event) => event.k === "entity_spawn");
  assert.equal(spawnEvents.length, 1);
  assert.equal(spawnEvents[0].id, "near-alice");
  const hurtEvents = parsed.events.filter((event) => event.k === "entity_hurt");
  assert.equal(hurtEvents.length, 1);
  assert.equal(hurtEvents[0].id, "near-hurt");
});

test("stop cancels every interval and recording can start again", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({ players: [alice] });
  runCommand("start");
  const firstRunIds = mock.activeRunIds();
  assert.equal(firstRunIds.length, 3);
  mock.advance(4);
  runCommand("stop");
  assert.equal(mock.activeRunIds().length, 0);
  assert.deepEqual(mock.clearedRunIds().slice().sort((a, b) => a - b), firstRunIds);
  const messageCount = mock.messages.length;
  mock.advance(40);
  assert.equal(mock.messages.length, messageCount);
  runCommand("status");
  assert.match(lastMessage(), /Status: idle, player Alice, events 5/);

  runCommand("start");
  const secondRunIds = mock.activeRunIds();
  assert.equal(secondRunIds.length, 3);
  assert.ok(secondRunIds.every((id) => !firstRunIds.includes(id)));
  mock.advance(2);
  runCommand("stop");
  assert.equal(mock.activeRunIds().length, 0);
  assert.deepEqual(
    mock.clearedRunIds().slice().sort((a, b) => a - b),
    firstRunIds.concat(secondRunIds).sort((a, b) => a - b),
  );
  const parsed = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  assert.equal(parsed.events.filter((event) => event.k === "player").length, 2);
  assert.equal(parsed.events.length, 4);
});

test("clear while recording stops without saving", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({ players: [alice] });
  runCommand("start");
  mock.advance(2);
  runCommand("stop");
  assert.equal(world.getDynamicProperty("rbr:count"), 1);

  runCommand("start");
  mock.advance(2);
  runCommand("clear");
  assert.match(lastMessage(), /Trace cleared\./);
  assert.equal(mock.activeRunIds().length, 0);
  assert.equal(world.getDynamicProperty("rbr:count"), 0);
  assert.equal(world.getDynamicProperty("rbr:c0"), undefined);
  runCommand("export");
  assert.match(lastMessage(), /No trace to export/);
});

test("malformed events and unrelated commands are ignored", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({ players: [alice] });
  mock.emitAfterEvent("playerBreakBlock", null);
  mock.emitAfterEvent("playerBreakBlock", { player: alice });
  mock.emitAfterEvent("playerPlaceBlock", {});
  mock.emitAfterEvent("entitySpawn", null);
  mock.emitAfterEvent("entitySpawn", { entity: null });
  mock.emitAfterEvent("entityHurt", null);
  mock.emitAfterEvent("entityHurt", {});
  mock.emitAfterEvent("entityRemove", null);
  mock.emitAfterEvent("entityRemove", {});
  mock.emitAfterEvent("playerLeave", null);
  mock.emitAfterEvent("scriptEventReceive", null);
  mock.emitScriptEvent("other:start");
  mock.emitScriptEvent("");
  mock.emitScriptEvent(undefined);
  assert.deepEqual(mock.messages, []);

  runCommand("help");
  assert.match(lastMessage(), /Record: \/scriptevent rbr:start \| stop \| status \| export \[start\] \[end\] \| clear/);

  runCommand("start");
  mock.emitAfterEvent("playerBreakBlock", null);
  mock.emitAfterEvent("playerBreakBlock", { player: alice });
  mock.emitAfterEvent("playerPlaceBlock", { player: alice });
  mock.emitAfterEvent("entitySpawn", { entity: null });
  mock.emitAfterEvent("entityRemove", {});
  mock.emitAfterEvent("entityHurt", {});
  mock.advance(2);
  runCommand("stop");
  const parsed = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  assert.equal(parsed.events.length, 4);
  assert.equal(parsed.events.filter((event) => event.k === "player").length, 2);
});

test("persists a multi-chunk trace and removes stale chunks on the next save", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({ players: [alice] });
  runCommand("start");
  for (let i = 0; i < 320; i++) {
    mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(alice, "minecraft:stone", { x: i, y: 63, z: 0 }));
  }
  runCommand("stop");

  const count = world.getDynamicProperty("rbr:count");
  assert.ok(count >= 2, "expected at least 2 chunks, got " + count);
  let text = "";
  for (let i = 0; i < count; i++) {
    const part = world.getDynamicProperty("rbr:c" + i);
    assert.equal(typeof part, "string");
    assert.ok(part.length <= Trace.PERSIST_CHUNK_SIZE);
    text += part;
  }
  assert.ok(text.length > Trace.PERSIST_CHUNK_SIZE);
  const parsed = Trace.parseTraceText(text);
  assert.equal(parsed.events.length, 323);
  assert.equal(parsed.events[0].note, "recording_started");
  assert.equal(parsed.events[1].k, "player");
  assert.equal(parsed.events[2].k, "break");
  assert.equal(parsed.events[parsed.events.length - 1].note, "recording_stopped");

  runCommand("start");
  mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(alice, "minecraft:dirt", { x: 1, y: 62, z: 1 }));
  runCommand("stop");
  assert.equal(world.getDynamicProperty("rbr:count"), 1);
  assert.equal(world.getDynamicProperty("rbr:c1"), undefined);
  assert.equal(world.getDynamicProperty("rbr:c" + count), undefined);
  const second = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  assert.equal(second.events.length, 4);
  assert.equal(second.events[2].block, "minecraft:dirt");
});

test("entity removals are recorded only for entities tracked within 64 blocks", async () => {
  const alice = createPlayer({ name: "Alice", id: "a", location: { x: 0, y: 64, z: 0 } });
  const nearOnStart = createEntity({
    id: "e-start-near", typeId: "minecraft:cow", location: { x: 4, y: 64, z: 0 },
  });
  const farOnStart = createEntity({
    id: "e-start-far", typeId: "minecraft:cow", location: { x: 200, y: 64, z: 0 },
  });
  await loadAddon({
    players: [alice],
    setup() {
      mock.addEntity(nearOnStart);
      mock.addEntity(farOnStart);
    },
  });
  runCommand("start");

  // Start scans nearby entities with Dimension.getEntities.
  mock.emitAfterEvent("entityRemove", entityRemoveEvent(nearOnStart));
  mock.emitAfterEvent("entityRemove", entityRemoveEvent(farOnStart));

  // A near spawn is tracked, then pruned by the next 20-tick scan after it moves away.
  const runner = createEntity({
    id: "e-runner", typeId: "minecraft:zombie", location: { x: 2, y: 64, z: 0 },
  });
  mock.emitAfterEvent("entitySpawn", entitySpawnEvent(runner));
  runner.location.x = 500;
  mock.advance(20);
  mock.emitAfterEvent("entityRemove", entityRemoveEvent(runner));

  // An entity seen only through a near hurt event is also tracked.
  const hurtOnly = createEntity({
    id: "e-hurt-only", typeId: "minecraft:pig", location: { x: 1, y: 64, z: 1 },
  });
  mock.emitAfterEvent("entityHurt", entityHurtEvent(hurtOnly, 1, "playerAttack"));
  mock.emitAfterEvent("entityRemove", entityRemoveEvent(hurtOnly));
  // A second removal of the same id is ignored.
  mock.emitAfterEvent("entityRemove", entityRemoveEvent(hurtOnly));

  // Small events still count as nearby.
  const spawnedNear = createEntity({
    id: "e-spawn-near", typeId: "minecraft:sheep", location: { x: 3, y: 64, z: -3 },
  });
  mock.emitAfterEvent("entitySpawn", entitySpawnEvent(spawnedNear));
  mock.emitAfterEvent("entityRemove", entityRemoveEvent(spawnedNear));

  runCommand("stop");
  const parsed = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  const removes = parsed.events.filter((event) => event.k === "entity_remove");
  assert.deepEqual(removes.map((event) => event.id), ["e-start-near", "e-hurt-only", "e-spawn-near"]);
  assert.ok(removes.every((event) => event.id !== "e-start-far" && event.id !== "e-runner"));
  assert.deepEqual(removes[0], {
    t: 0, k: "entity_remove", id: "e-start-near", type: "minecraft:cow", dim: "minecraft:overworld",
  });
});

test("nearby getEntities scan failure does not stop tracking from events", async () => {
  const alice = createPlayer({ name: "Alice", id: "a", location: { x: 0, y: 64, z: 0 } });
  const near = createEntity({ id: "e-near", typeId: "minecraft:cow", location: { x: 2, y: 64, z: 0 } });
  await loadAddon({
    players: [alice],
    setup() {
      mock.addEntity(near);
      mock.setGetEntitiesFailure(true);
    },
  });
  runCommand("start");
  mock.advance(20);
  // Start and world scans failed, so the pre-existing entity is not tracked.
  mock.emitAfterEvent("entityRemove", entityRemoveEvent(near));
  // Spawn and hurt events still track nearby entities.
  const spawned = createEntity({ id: "e-new", typeId: "minecraft:zombie", location: { x: 1, y: 64, z: 0 } });
  mock.emitAfterEvent("entitySpawn", entitySpawnEvent(spawned));
  mock.emitAfterEvent("entityRemove", entityRemoveEvent(spawned));
  runCommand("stop");
  const parsed = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  const removes = parsed.events.filter((event) => event.k === "entity_remove");
  assert.deepEqual(removes.map((event) => event.id), ["e-new"]);
  assert.equal(parsed.events.filter((event) => event.k === "world").length, 1);
});

test("export reports exact RBR| and RBR+| chunk counts", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({ players: [alice] });
  runCommand("start");
  mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(alice, "minecraft:stone", { x: 1, y: 63, z: 0 }));
  runCommand("stop");
  const savedText = storedText();
  const expectedLines = Trace.chatLines(savedText);
  assert.equal(expectedLines[expectedLines.length - 1], "RBR|END");
  const expectedChunks = expectedLines.slice(0, -1);
  const expectedStarts = expectedChunks.filter((line) => line.startsWith("RBR|"));
  const expectedConts = expectedChunks.filter((line) => line.startsWith("RBR+|"));
  assert.ok(expectedStarts.length > 0);
  assert.ok(expectedConts.length > 0, "the header line is longer than one 200-char chunk");
  assert.equal(expectedStarts.length + expectedConts.length, expectedChunks.length);

  runCommand("export");
  const exported = traceChatLines();
  assert.deepEqual(exported, expectedLines);
  const chunks = exported.filter((line) => line !== "RBR|END");
  assert.deepEqual(chunks, expectedChunks);
  assert.equal(chunks.filter((line) => line.startsWith("RBR|")).length, expectedStarts.length);
  assert.equal(chunks.filter((line) => line.startsWith("RBR+|")).length, expectedConts.length);

  const match = /Export sent: (\d+) events in (\d+) chat chunks \((\d+) RBR\| lines, (\d+) RBR\+\| lines, followed by RBR\|END\)/.exec(lastMessage());
  assert.ok(match, "export summary must report chunk counts by prefix: " + lastMessage());
  const parsed = Trace.parseTraceText(savedText);
  assert.equal(Number(match[1]), parsed.events.length);
  assert.equal(Number(match[2]), chunks.length);
  assert.equal(Number(match[3]), expectedStarts.length);
  assert.equal(Number(match[4]), expectedConts.length);
  assert.equal(Number(match[2]), Number(match[3]) + Number(match[4]));
  assert.notEqual(Number(match[2]), exported.length, "RBR|END is not counted as a chunk");
  assert.equal(Trace.joinExportLines(exported), savedText);
});

test("paged export sends only the requested chunks and keeps joining exact", async () => {
  const alice = createPlayer({ name: "Alice", id: "a" });
  await loadAddon({ players: [alice] });
  runCommand("start");
  for (let i = 0; i < 24; i++) {
    mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(alice, "minecraft:stone", { x: i, y: 63, z: 0 }));
  }
  runCommand("stop");
  const savedText = storedText();
  const expectedLines = Trace.chatLines(savedText);
  const expectedChunks = expectedLines.slice(0, -1);
  assert.ok(expectedChunks.length >= 4, "expected at least 4 chunks, got " + expectedChunks.length);

  // Invalid ranges send a usage message and no trace lines.
  runCommandMessage("export", "0");
  assert.match(lastMessage(), /Export range: \/scriptevent rbr:export \[start\] \[end\]/);
  runCommandMessage("export", "3 2");
  assert.match(lastMessage(), /Export range:/);
  runCommandMessage("export", "999");
  assert.match(lastMessage(), /Export range starts after the last chunk/);
  assert.equal(traceChatLines().length, 0);

  // Page 1: chunks 1-2, no END marker yet.
  runCommandMessage("export", "1 2");
  const firstPage = traceChatLines();
  assert.deepEqual(firstPage, expectedChunks.slice(0, 2));
  assert.ok(firstPage.every((line) => /^RBR\+?\|\d+\/\d+\|/.test(line)), "paged chunks carry seq/total numbers");
  assert.ok(!firstPage.includes("RBR|END"));
  assert.match(lastMessage(), /Export sent chunks 1-2 of \d+ \(\d+ RBR\| lines, \d+ RBR\+\| lines\)\. Run \/scriptevent rbr:export 3 \d+ for the rest\./);

  // Remaining chunks: 3 to end, includes END and joins to the original trace.
  runCommandMessage("export", "3 " + expectedChunks.length);
  const rest = traceChatLines().filter((line) => !firstPage.includes(line));
  assert.deepEqual(rest, expectedLines.slice(2));
  assert.equal(rest[rest.length - 1], "RBR|END");
  assert.match(lastMessage(), /followed by RBR\|END\)\./);
  assert.equal(Trace.joinExportLines(firstPage.concat(rest)), savedText);
  assert.deepEqual(Trace.parseTraceText(Trace.joinExportLines(firstPage.concat(rest))), Trace.parseTraceText(savedText));

  // Missing page, duplicated page, out-of-order pages and damaged chunk data are handled.
  assert.throws(() => Trace.joinExportLines(rest), /missing chunk\(s\): 1-2/);
  assert.throws(() => Trace.joinExportLines(firstPage), /missing chunk\(s\): 3-\d+/);
  assert.equal(Trace.joinExportLines(firstPage.concat(firstPage, rest)), savedText);
  assert.equal(Trace.joinExportLines(rest.concat(firstPage)), savedText);
  const damaged = firstPage.slice();
  damaged[0] = damaged[0].replace(/\{.*$/, "{broken");
  assert.throws(() => Trace.parseTraceText(Trace.joinExportLines(damaged.concat(rest))));

  // A single start value exports from that chunk to the end.
  const before = traceChatLines().length;
  runCommandMessage("export", "2");
  const tail = traceChatLines().slice(before);
  assert.deepEqual(tail, expectedLines.slice(1));
  assert.equal(tail[tail.length - 1], "RBR|END");
});

test("weather changes and world day are recorded only while recording", async () => {
  const alice = createPlayer({ name: "Alice", id: "a", location: { x: 0, y: 64, z: 0 } });
  const bob = createPlayer({ name: "Bob", id: "b", location: { x: 400, y: 64, z: 0 } });
  await loadAddon({ players: [alice, bob], day: 7 });
  // Idle weather change is ignored.
  mock.emitAfterEvent("weatherChange", weatherChangeEvent("Rain", "Clear", "minecraft:overworld"));
  assert.deepEqual(mock.messages, []);

  runCommand("start");
  mock.advance(20);
  mock.emitAfterEvent("weatherChange", weatherChangeEvent("Thunder", "Rain", "minecraft:overworld"));
  // Weather in another dimension is ignored.
  mock.emitAfterEvent("weatherChange", weatherChangeEvent("Clear", "Rain", "minecraft:nether"));
  runCommand("stop");

  const parsed = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  const weather = parsed.events.filter((event) => event.k === "weather");
  assert.deepEqual(weather, [{
    t: 20, k: "weather", weather: "Thunder", previous: "Rain", dim: "minecraft:overworld",
  }]);
  const worldEvents = parsed.events.filter((event) => event.k === "world");
  assert.equal(worldEvents.length, 1);
  assert.equal(worldEvents[0].day, 7);
  assert.equal(worldEvents[0].timeOfDay, 1000);

  // getDay missing is safe: the world sample still records timeOfDay.
  await loadAddon({
    players: [alice],
    setup() {
      mock.setDayAvailable(false);
    },
  });
  runCommand("start");
  mock.advance(20);
  runCommand("stop");
  const withoutDay = Trace.parseTraceText(world.getDynamicProperty("rbr:c0"));
  const worldWithoutDay = withoutDay.events.filter((event) => event.k === "world");
  assert.equal(worldWithoutDay.length, 1);
  assert.equal("day" in worldWithoutDay[0], false);
});

// ------------------------------------------------------------------ runner

let passed = 0;
let failed = 0;
for (const item of tests) {
  try {
    await item.fn();
    passed++;
    console.log("ok - " + item.name);
  } catch (error) {
    failed++;
    console.error("FAIL - " + item.name);
    console.error(error && error.stack ? error.stack : error);
  }
}
if (failed > 0) {
  console.error(failed + " failed, " + passed + " passed");
  process.exit(1);
}
console.log("main.js runtime tests passed: " + passed + " tests");
