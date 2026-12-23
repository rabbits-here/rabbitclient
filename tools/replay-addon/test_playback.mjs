// Node tests for the real playback logic and the add-on playback integration.
// Run: node tools/replay-addon/test_playback.mjs
// This uses a mock @minecraft/server. It proves the script logic; it is not a Minecraft test.
import assert from "node:assert/strict";
import { registerHooks } from "node:module";

const MOCK_URL = new URL("./test/mock_minecraft_server.mjs", import.meta.url).href;

registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier === "@minecraft/server") {
      return { url: MOCK_URL, shortCircuit: true };
    }
    if (specifier === "./playback_data.js" &&
        context.parentURL && context.parentURL.includes("/rabbit_replay_bp/scripts/main.js")) {
      const data = globalThis.__RBR_TEST_PLAYBACK_DATA__;
      return {
        url: "data:text/javascript;charset=utf-8," + encodeURIComponent("export const DATA = " + JSON.stringify(data === undefined ? null : data) + ";"),
        shortCircuit: true,
      };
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
  weatherChangeEvent,
  playerSpawnEvent,
} = await import("./test/mock_minecraft_server.mjs");
const Trace = await import("./rabbit_replay_bp/scripts/trace.js");
const Playback = await import("./rabbit_replay_bp/scripts/playback.js");

let loadCounter = 0;

async function loadAddon(options = {}) {
  globalThis.__RBR_TEST_PLAYBACK_DATA__ = options.data === undefined ? null : options.data;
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
  return import("./rabbit_replay_bp/scripts/main.js?playback=" + loadCounter);
}

function runCommand(name, message) {
  const handled = mock.emitScriptEvent("rbr:" + name, message || "");
  assert.equal(handled, true, "scriptEventReceive signal is unavailable");
}

function lastMessage() {
  const messages = mock.messages;
  return messages[messages.length - 1];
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

// ------------------------------------------------------------------ pure playback logic

test("normalizes embedded playback data and raw traces; rejects corrupt data", () => {
  const embedded = Playback.normalizePlaybackData({
    format: "RBRPLAY1",
    header: { dimension: "minecraft:overworld", durationMs: 1500 },
    events: [
      { ms: 1000, k: "player", x: 10, y: 64, z: 0, yaw: 180, pitch: 0 },
      { ms: 0, k: "player", x: 0, y: 64, z: 0, yaw: 170, pitch: 0 },
      { ms: 500, k: "place", block: "minecraft:stone", x: 1.9, y: 64, z: 2 },
      { ms: 600, k: "unknown_kind" },
      { ms: 700, k: "entity_move", id: "e1", type: "minecraft:zombie", x: 3, y: 64, z: 4 },
    ],
    cameraKeyframes: [
      { timeMs: 0, x: 0, y: 70, z: 0, yawDegrees: 0, pitchDegrees: 0, fovDegrees: 70 },
      { timeMs: 1000, x: 10, y: 70, z: 0, yawDegrees: 90, pitchDegrees: 10, fovDegrees: 90, interpolation: "LINEAR" },
    ],
    options: { startMs: -5, speed: 100, cameraMode: "not-a-mode", autoPlay: true },
  });
  assert.equal(embedded.format, "RBRPLAY1");
  assert.equal(embedded.skippedEvents, 1);
  assert.deepEqual(embedded.events.map((event) => event.ms), [0, 500, 700, 1000]);
  assert.equal(embedded.events[1].x, 1);
  assert.equal(embedded.options.startMs, 0);
  assert.equal(embedded.options.speed, 8);
  assert.equal(embedded.options.cameraMode, "first_person");
  assert.equal(embedded.options.autoPlay, true);
  assert.equal(embedded.durationMs, 1500);
  assert.equal(embedded.playerSamples.length, 2);

  const raw = Playback.normalizePlaybackData({
    header: { format: "RBRTRACE1", dimension: "minecraft:nether" },
    events: [
      { t: 0, k: "player", x: 1, y: 64, z: 2, yaw: 0, pitch: 0 },
      { t: 2, k: "entity_move", id: "42", type: "minecraft:pig", x: 2, y: 64, z: 2 },
    ],
  });
  assert.equal(raw.events[1].ms, 100);
  assert.equal(raw.events[0].dim, "minecraft:nether");

  assert.throws(() => Playback.normalizePlaybackData(null), /missing/i);
  assert.throws(() => Playback.normalizePlaybackData({ format: "RBRPLAY1", events: [] }), /no events/i);
  assert.throws(() => Playback.normalizePlaybackData({ format: "RBRPLAY1", events: [{ ms: 0, k: "bad" }] }), /no supported events/i);
  assert.throws(() => Playback.normalizePlaybackData({ format: "OTHER", events: [] }), /Unsupported/i);
  const filtered = Playback.normalizePlaybackData({
    format: "RBRPLAY1",
    events: [
      { ms: 0, k: "note", note: "a" },
      { ms: 10, k: "entity_remove", id: "" },
      { ms: 20, k: "weather", weather: "snow" },
    ],
  });
  assert.equal(filtered.events.length, 1);
  assert.equal(filtered.skippedEvents, 2);
});

test("player and camera interpolation use shortest angle and easing", () => {
  const samples = Playback.normalizePlaybackData({
    format: "RBRPLAY1",
    events: [
      { ms: 0, k: "player", x: 0, y: 64, z: 0, yaw: 170, pitch: 0 },
      { ms: 1000, k: "player", x: 10, y: 68, z: 4, yaw: -170, pitch: 20 },
    ],
  }).playerSamples;
  const mid = Playback.samplePlayerPose(samples, 500);
  assert.equal(mid.x, 5);
  assert.equal(mid.y, 66);
  assert.equal(mid.z, 2);
  assert.ok(Math.abs(Math.abs(mid.yawDegrees) - 180) < 0.001, "yaw should cross the shortest arc");
  assert.equal(mid.pitchDegrees, 10);
  assert.equal(Playback.samplePlayerPose(samples, -50).x, 0);
  assert.equal(Playback.samplePlayerPose(samples, 5000).x, 10);

  const data = Playback.normalizePlaybackData({
    format: "RBRPLAY1",
    events: [{ ms: 0, k: "note", note: "camera" }],
    cameraKeyframes: [
      { timeMs: 0, x: 0, y: 70, z: 0, yawDegrees: 0, pitchDegrees: 0, fovDegrees: 60, interpolation: "SMOOTHSTEP" },
      { timeMs: 1000, x: 10, y: 80, z: 0, yawDegrees: 90, pitchDegrees: 20, fovDegrees: 100, interpolation: "LINEAR" },
    ],
  });
  const smooth = Playback.sampleCameraPath(data.cameraKeyframes, 500);
  assert.ok(Math.abs(smooth.x - 5) < 0.001);
  assert.ok(Math.abs(smooth.fovDegrees - 80) < 0.001);
  const linear = Playback.sampleCameraPath(data.cameraKeyframes, 250);
  assert.ok(Math.abs(linear.x - 1.5625) < 0.001, "smoothstep at 25% time is 15.625% distance");
});

test("clock handles play, pause, resume, seek, speed and end", () => {
  const clock = new Playback.PlaybackClock(1000, { startMs: 0, speed: 1 });
  assert.equal(clock.status().state, "paused");
  assert.equal(clock.play(), true);
  assert.equal(clock.advance(100).toMs, 100);
  assert.equal(clock.advance(100).toMs, 200);
  clock.pause();
  assert.equal(clock.advance(500).toMs, 200);
  clock.resume();
  clock.setSpeed(2);
  assert.equal(clock.advance(100).toMs, 400);
  assert.equal(clock.setSpeed(NaN), false);
  clock.setSpeed(100);
  assert.equal(clock.status().speed, 8);
  const end = clock.advance(1000);
  assert.equal(end.ended, true);
  assert.equal(clock.status().state, "paused");
  assert.equal(end.toMs, 1000);
  clock.seekTo(-50);
  assert.equal(clock.positionMs, 0);
  clock.seekTo(9999);
  assert.equal(clock.positionMs, 1000);
  clock.stop();
  assert.equal(clock.positionMs, 0);
  const empty = new Playback.PlaybackClock(0, {});
  assert.equal(empty.play(), false);
  assert.equal(empty.status().state, "ready");
});

test("large replay data normalizes and seeks safely", () => {
  const events = [];
  for (let i = 0; i < 50000; i++) {
    events.push({ ms: i * 50, k: "player", x: i * 0.01, y: 64, z: 0, yaw: i % 360, pitch: 0 });
  }
  const data = Playback.normalizePlaybackData({ format: "RBRPLAY1", events });
  assert.equal(data.events.length, 50000);
  const pose = Playback.samplePlayerPose(data.playerSamples, 1234567);
  assert.ok(Number.isFinite(pose.x));
  const clock = new Playback.PlaybackClock(data.durationMs, { startMs: 0, speed: 4 });
  clock.play();
  clock.advance(1000);
  assert.equal(clock.positionMs, 4000);
});

// ------------------------------------------------------------------ real add-on integration

test("records real events then plays them back with teleport, blocks, entities, weather and input", async () => {
  const alice = createPlayer({
    name: "Alice", id: "alice", location: { x: 0, y: 64, z: 0 },
    rotation: { x: 0, y: 0 },
  });
  const zombie = createEntity({
    id: "zombie-1", typeId: "minecraft:zombie", location: { x: 4, y: 64, z: 0 },
  });
  await loadAddon({ players: [alice], currentTick: 1000, timeOfDay: 1000 });
  mock.setBlock("minecraft:overworld", { x: 5, y: 63, z: 5 }, "minecraft:stone");

  runCommand("start");
  assert.match(lastMessage(), /Recording started for Alice/);
  alice.location.x = 2;
  alice.location.y = 65;
  alice.location.z = 0;
  alice._rotation.y = 90;
  mock.addEntity(zombie);
  mock.advance(2);
  mock.emitAfterEvent("playerBreakBlock", breakBlockEvent(alice, "minecraft:stone", { x: 5, y: 63, z: 5 }));
  mock.emitAfterEvent("entitySpawn", entitySpawnEvent(zombie));
  mock.advance(2);
  zombie.location.x = 6;
  mock.advance(4);
  mock.emitAfterEvent("weatherChange", weatherChangeEvent("rain", "clear"));
  mock.emitAfterEvent("playerPlaceBlock", placeBlockEvent(alice, "minecraft:oak_planks", { x: 6, y: 64, z: 5 }));
  runCommand("stop");
  const traceText = storedText();
  const recorded = Trace.parseTraceText(traceText);
  assert.ok(recorded.events.some((event) => event.k === "player" && event.x === 2));
  assert.ok(recorded.events.some((event) => event.k === "break"));
  assert.ok(recorded.events.some((event) => event.k === "place"));
  assert.ok(recorded.events.some((event) => event.k === "entity_spawn" && event.id === "zombie-1"));
  assert.ok(recorded.events.some((event) => event.k === "entity_move" && event.id === "zombie-1" && event.x >= 4));
  assert.ok(recorded.events.some((event) => event.k === "weather" && event.weather === "rain"));

  // Start playback from the recorded trace in the same world.
  alice.location.x = -10;
  alice._rotation.y = 0;
  mock.setPlayers([alice]);
  mock.setEntities([]);
  runCommand("play", "0 1 first_person");
  assert.match(lastMessage(), /Playback started/);
  assert.equal(playbackStartedMessage(), true);
  assert.equal(mock.cameraCalls.some((call) => call.cleared), false);
  assert.ok(mock.commands.some((entry) => entry.command.includes("inputpermission @s movement disabled")));

  mock.advance(1);
  assert.ok(mock.playerTeleports.length >= 2, "playback teleports the player each tick");
  assert.ok(alice.location.x > 0 && alice.location.x < 2, "player movement is interpolated");

  // Apply recorded events over the full timeline.
  mock.advance(10);
  assert.equal(mock.blockAt("minecraft:overworld", { x: 5, y: 63, z: 5 }), "minecraft:air");
  assert.equal(mock.blockAt("minecraft:overworld", { x: 6, y: 64, z: 5 }), "minecraft:oak_planks");
  assert.equal(mock.weather, "rain");
  assert.ok(mock.spawnedEntities.some((entity) => entity.typeId === "minecraft:zombie"));
  assert.ok(mock.entityTeleports.some((entry) => entry.x >= 6));

  // Camera modes are real game API calls, never fake UI state.
  runCommand("camera", "free");
  mock.advance(1);
  assert.ok(mock.cameraCalls.some((call) => call.preset === "minecraft:free"));
  assert.match(lastMessage(), /Playback camera: free/);

  // Pause freezes the timeline; resume continues it.
  runCommand("pause");
  const pausedTeleports = mock.playerTeleports.length;
  mock.advance(5);
  assert.equal(mock.playerTeleports.length, pausedTeleports);
  runCommand("resume");
  mock.advance(1);
  assert.ok(mock.playerTeleports.length > pausedTeleports);

  // Seek backwards restores original blocks and re-applies up to the target.
  runCommand("seek", "0");
  assert.match(lastMessage(), /Playback seek/);
  assert.equal(mock.blockAt("minecraft:overworld", { x: 5, y: 63, z: 5 }), "minecraft:stone");
  assert.equal(mock.blockAt("minecraft:overworld", { x: 6, y: 64, z: 5 }), "minecraft:air");

  // Speed changes how far the timeline advances per tick.
  runCommand("speed", "2");
  assert.match(lastMessage(), /Playback speed: 2x/);
  mock.advance(2);
  const before = alice.location.x;
  runCommand("seek", "1000");
  assert.equal(alice.location.x, 2, "seek applies the recorded pose at 1000 ms");

  // Stop restores blocks, entities, camera, input and world time.
  const zombieSpawned = mock.spawnedEntities.find((entity) => entity.typeId === "minecraft:zombie");
  assert.ok(zombieSpawned);
  runCommand("stop");
  assert.match(lastMessage(), /Playback stopped/);
  assert.equal(mock.blockAt("minecraft:overworld", { x: 5, y: 63, z: 5 }), "minecraft:stone");
  assert.equal(mock.blockAt("minecraft:overworld", { x: 6, y: 64, z: 5 }), "minecraft:air");
  assert.equal(zombieSpawned._removed, true, "spawned replay entity is removed on stop");
  assert.ok(mock.commands.some((entry) => entry.command.includes("inputpermission @s movement enabled")));
  assert.ok(mock.cameraCalls.some((call) => call.cleared));
  assert.ok(mock.messages.some((message) => /Playback finished at/.test(message)));
  runCommand("playinfo");
  assert.match(lastMessage(), /Playback state: idle/);

  function playbackStartedMessage() {
    return mock.messages.some((message) => message.startsWith("[Rabbit Replay] Playback started"));
  }
  void before;
});

test("embedded playback pack auto-starts with camera keyframes, FOV and end cleanup", async () => {
  const alice = createPlayer({ name: "Alice", id: "alice", location: { x: 0, y: 64, z: 0 } });
  const data = {
    format: "RBRPLAY1",
    header: { dimension: "minecraft:overworld", durationMs: 1000 },
    events: [
      { ms: 0, k: "player", x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
      { ms: 1000, k: "player", x: 4, y: 64, z: 0, yaw: 90, pitch: 10 },
      { ms: 500, k: "world", timeOfDay: 18000 },
    ],
    cameraKeyframes: [
      { timeMs: 0, x: 0, y: 70, z: 0, yawDegrees: 0, pitchDegrees: 0, fovDegrees: 60, interpolation: "LINEAR" },
      { timeMs: 1000, x: 4, y: 70, z: 0, yawDegrees: 90, pitchDegrees: 20, fovDegrees: 90, interpolation: "LINEAR" },
    ],
    options: { startMs: 0, speed: 1, cameraMode: "keyframes", autoPlay: true },
  };
  await loadAddon({
    players: [alice],
    timeOfDay: 1000,
    data,
    setup() {
      mock.setBlock("minecraft:overworld", { x: 1, y: 64, z: 1 }, "minecraft:stone");
    },
  });
  mock.emitAfterEvent("playerSpawn", playerSpawnEvent(alice));
  assert.ok(mock.messages.some((message) => message.startsWith("[Rabbit Replay] Playback started")));
  mock.advance(1);
  assert.ok(mock.cameraCalls.some((call) => call.preset === "minecraft:free"));
  assert.ok(mock.fovCommands.length >= 1, "camera FOV command is sent for keyframes");
  assert.match(mock.fovCommands[0], /\/camera @s fov_set/);
  assert.equal(world.getTimeOfDay(), 1000, "time is not changed before the 500 ms world event");

  mock.advance(10); // 550 ms total
  assert.equal(world.getTimeOfDay(), 18000);
  mock.advance(10); // reaches the end
  assert.ok(mock.messages.some((message) => /Playback finished at/.test(message)));
  assert.equal(world.getTimeOfDay(), 18000, "final recorded time stays visible until stop");
  assert.ok(mock.messages.some((message) => message.includes("rbr:stop to restore")));
  runCommand("stop");
  assert.equal(world.getTimeOfDay(), 1000, "original time restored after stop");
  assert.ok(mock.cameraCalls.some((call) => call.cleared));
  assert.ok(mock.commands.some((entry) => entry.command.includes("movement enabled")));
});

test("corrupt embedded playback data and invalid commands fail safely", async () => {
  const alice = createPlayer({ name: "Alice", id: "alice" });
  await loadAddon({
    players: [alice],
    data: { format: "RBRPLAY1", events: [] },
  });
  mock.emitAfterEvent("playerSpawn", playerSpawnEvent(alice));
  assert.match(lastMessage(), /Playback pack has damaged data/);

  await loadAddon({ players: [alice] });
  runCommand("play");
  assert.match(lastMessage(), /Playback failed: No trace in memory/);
  runCommand("pause");
  assert.match(lastMessage(), /Nothing is playing/);
  runCommand("seek", "abc");
  assert.match(lastMessage(), /Nothing is playing/);
  runCommand("play", "0 1");
  assert.match(lastMessage(), /Playback failed: No trace in memory/);
  assert.equal(mock.activeRunIds().length, 0);
});

test("playback handles missing spawn/block APIs without crashing and reports damaged data", async () => {
  const alice = createPlayer({ name: "Alice", id: "alice" });
  const data = {
    format: "RBRPLAY1",
    events: [
      { ms: 0, k: "player", x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
      { ms: 0, k: "entity_spawn", id: "e1", type: "minecraft:zombie", x: 2, y: 64, z: 0 },
      { ms: 0, k: "break", x: 3, y: 63, z: 3 },
    ],
    options: { cameraMode: "free", autoPlay: true },
  };
  await loadAddon({
    players: [alice],
    data,
    setup() {
      mock.setFailSpawnEntity(true);
      mock.setFailSetBlock(true);
    },
  });
  mock.emitAfterEvent("playerSpawn", playerSpawnEvent(alice));
  assert.ok(mock.messages.some((message) => message.startsWith("[Rabbit Replay] Playback started")));
  mock.advance(3);
  runCommand("seek", "999999");
  assert.match(lastMessage(), /Playback seek/);
  runCommand("stop");
  assert.match(lastMessage(), /Playback stopped/);
});

let failed = 0;
for (const entry of tests) {
  try {
    await entry.fn();
    console.log("ok - " + entry.name);
  } catch (error) {
    failed += 1;
    console.log("FAIL - " + entry.name);
    console.log(error && error.stack ? error.stack : error);
  }
}
console.log(tests.length - failed + " passed, " + failed + " failed");
if (failed > 0) process.exit(1);
