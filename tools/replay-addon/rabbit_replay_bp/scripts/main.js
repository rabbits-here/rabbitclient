/**
 * Rabbit Replay Recorder — Bedrock behavior pack script.
 *
 * Uses only the stable @minecraft/server API (1.17.0, Minecraft 1.21.60+).
 * Records a PARTIAL trace: sampled player pose, player block break/place, nearby entity
 * spawn/remove/hurt, and world time. It does not record client packets, full block state,
 * inventory, FOV, or anything outside the loaded area.
 *
 * Commands (cheats must be on):
 *   /scriptevent rbr:start    start a new recording
 *   /scriptevent rbr:stop     stop and save the trace in world dynamic properties
 *   /scriptevent rbr:status   show recording state and event count
 *   /scriptevent rbr:export [start] [end]  print the trace to chat in RBR| chunks (copy them to a file);
 *                                          optional 1-based chunk range for long traces
 *   /scriptevent rbr:clear    delete the stored trace
 *   /scriptevent rbr:help     show these commands
 */
import { world, system } from "@minecraft/server";
import * as Trace from "./trace.js";
import * as Playback from "./playback.js";
import { DATA as EMBEDDED_PLAYBACK } from "./playback_data.js";

const SAMPLE_INTERVAL = Trace.SAMPLE_INTERVAL_TICKS;
const ENTITY_SAMPLE_INTERVAL = 4;
const ENTITY_RADIUS = 64;
const ENTITY_RADIUS_SQ = ENTITY_RADIUS * ENTITY_RADIUS;
const PREFIX = "[Rabbit Replay] ";
const PERSIST_CHUNK_LIMIT = Math.ceil(Trace.MAX_PERSIST_CHARS / Trace.PERSIST_CHUNK_SIZE);

let trace = null;
let active = false;
let startTick = 0;
let ownerName = "";
let ownerId = "";
let sampleRun = null;
let worldRun = null;
let entitySampleRun = null;
let limitStopped = false;
// Entity id -> typeId for entities seen within ENTITY_RADIUS of the owner.
// EntityRemoveAfterEvent has no location in @minecraft/server 1.17.0, so removals are
// filtered by this tracked id set instead of guessing a position.
let nearbyEntityTypes = new Map();
let nearbyEntities = new Map();
let lastEntitySamples = new Map();

// Real playback state. null when idle. Playback applies recorded data to the current
// test world, spawns/removes entities, restores changed blocks, and drives the camera.
let playback = null;
let playbackAutoStarted = false;
let embeddedPlayback = null;
let embeddedPlaybackError = null;
if (EMBEDDED_PLAYBACK !== null && EMBEDDED_PLAYBACK !== undefined) {
  try {
    embeddedPlayback = Playback.normalizePlaybackData(EMBEDDED_PLAYBACK);
  } catch (error) {
    embeddedPlaybackError = String(error && error.message ? error.message : error);
  }
}

function tick() {
  const value = system.currentTick - startTick;
  return value < 0 ? 0 : value;
}

function subscribe(signal, handler) {
  try {
    if (signal && typeof signal.subscribe === "function") signal.subscribe(handler);
  } catch (ignored) {
  }
}

function allPlayers() {
  try {
    return world.getAllPlayers();
  } catch (ignored) {
    return [];
  }
}

function ownerPlayer() {
  if (!ownerId) return null;
  const list = allPlayers();
  for (let i = 0; i < list.length; i++) {
    if (list[i].id === ownerId) return list[i];
  }
  return null;
}

function distanceSq(a, b) {
  const dx = a.x - b.x;
  const dy = a.y - b.y;
  const dz = a.z - b.z;
  return dx * dx + dy * dy + dz * dz;
}

function nearOwner(location, player) {
  try {
    return distanceSq(location, player.location) <= ENTITY_RADIUS_SQ;
  } catch (ignored) {
    return false;
  }
}

function rememberNearby(entity, player) {
  try {
    if (!entity || entity.typeId === "minecraft:player") return false;
    if (!nearOwner(entity.location, player)) return false;
    const id = String(entity.id);
    if (!id) return false;
    nearbyEntityTypes.set(id, String(entity.typeId));
    return true;
  } catch (ignored) {
    return false;
  }
}

// Keeps the tracked id set in sync with the dimension snapshot (official
// Dimension.getEntities with EntityQueryOptions). Unsaved or unavailable queries are ignored.
function refreshNearby(player) {
  try {
    const dimension = player.dimension;
    if (!dimension || typeof dimension.getEntities !== "function") return;
    const found = dimension.getEntities({
      location: player.location,
      maxDistance: ENTITY_RADIUS,
      excludeTypes: ["minecraft:player"],
    });
    const seen = new Map();
    const entities = new Map();
    for (let i = 0; i < found.length; i++) {
      try {
        const entity = found[i];
        if (!entity || entity.typeId === "minecraft:player") continue;
        if (!nearOwner(entity.location, player)) continue;
        const id = String(entity.id);
        if (id) {
          seen.set(id, String(entity.typeId));
          entities.set(id, entity);
        }
      } catch (ignored) {
      }
    }
    nearbyEntityTypes = seen;
    nearbyEntities = entities;
  } catch (ignored) {
  }
}

function blockId(block) {
  try {
    if (block && block.typeId) return String(block.typeId);
  } catch (ignored) {
  }
  try {
    return String(block.type.id);
  } catch (ignored) {
    return "unknown";
  }
}

function dimensionId(dimension) {
  try {
    return String(dimension.id);
  } catch (ignored) {
    return "";
  }
}

function record(event) {
  if (!active || trace === null) return false;
  if (trace.events.length >= Trace.MAX_EVENTS) {
    if (!limitStopped) {
      limitStopped = true;
      Trace.addNote(trace, "event_limit_reached", tick());
      world.sendMessage(PREFIX + "Event limit reached (" + Trace.MAX_EVENTS + "). Recording stopped.");
      stopRecording(true);
    }
    return false;
  }
  return Trace.addEvent(trace, event);
}

// ------------------------------------------------------------------ samples

function samplePlayer() {
  if (!active) return;
  const player = ownerPlayer();
  if (!player) return;
  try {
    const rot = player.getRotation();
    const event = {
      t: tick(),
      k: "player",
      x: player.location.x,
      y: player.location.y,
      z: player.location.z,
      yaw: rot.y,
      pitch: rot.x,
      dim: dimensionId(player.dimension),
    };
    try {
      const velocity = player.getVelocity();
      event.vx = velocity.x;
      event.vy = velocity.y;
      event.vz = velocity.z;
    } catch (ignored) {
    }
    try {
      event.slot = player.selectedSlotIndex;
    } catch (ignored) {
    }
    const flags = [
      ["onGround", "isOnGround"], ["jumping", "isJumping"], ["falling", "isFalling"],
      ["sprinting", "isSprinting"], ["sneaking", "isSneaking"], ["swimming", "isSwimming"],
      ["gliding", "isGliding"],
    ];
    for (let i = 0; i < flags.length; i++) {
      try {
        const value = player[flags[i][1]];
        if (typeof value === "boolean") event[flags[i][0]] = value;
      } catch (ignored) {
      }
    }
    record(event);
  } catch (ignored) {
  }
}

// Samples nearby entity movement so playback can reproduce entity motion, not only spawn/remove.
function sampleEntities() {
  if (!active) return;
  const player = ownerPlayer();
  if (!player) return;
  refreshNearby(player);
  for (const entry of nearbyEntities) {
    const id = entry[0];
    const entity = entry[1];
    try {
      const loc = entity.location;
      if (!loc) continue;
      let rot = { x: 0, y: 0 };
      try {
        if (typeof entity.getRotation === "function") rot = entity.getRotation();
      } catch (ignored) {
      }
      const previous = lastEntitySamples.get(id);
      const moved = !previous ||
        Math.abs(previous.x - loc.x) > 0.02 || Math.abs(previous.y - loc.y) > 0.02 ||
        Math.abs(previous.z - loc.z) > 0.02 || Math.abs(previous.yaw - rot.y) > 0.5 ||
        Math.abs(previous.pitch - rot.x) > 0.5;
      if (!moved) continue;
      lastEntitySamples.set(id, { x: loc.x, y: loc.y, z: loc.z, yaw: rot.y, pitch: rot.x });
      record({
        t: tick(),
        k: "entity_move",
        id: id,
        type: String(entity.typeId || ""),
        x: loc.x,
        y: loc.y,
        z: loc.z,
        yaw: rot.y,
        pitch: rot.x,
        dim: dimensionId(entity.dimension),
      });
    } catch (ignored) {
    }
  }
}

function sampleWorld() {
  if (!active) return;
  const player = ownerPlayer();
  if (!player) return;
  refreshNearby(player);
  try {
    if (typeof world.getTimeOfDay !== "function") return;
    const event = {
      t: tick(),
      k: "world",
      timeOfDay: world.getTimeOfDay(),
      dim: dimensionId(player.dimension),
    };
    try {
      if (typeof world.getDay === "function") event.day = world.getDay();
    } catch (ignored) {
    }
    record(event);
  } catch (ignored) {
  }
}

// ------------------------------------------------------------------ game events

subscribe(world.afterEvents.playerBreakBlock, function (event) {
  if (!active || !event || !event.player || event.player.name !== ownerName) return;
  try {
    record({
      t: tick(),
      k: "break",
      block: event.brokenBlockPermutation ? String(event.brokenBlockPermutation.type.id) : "unknown",
      x: event.block.location.x,
      y: event.block.location.y,
      z: event.block.location.z,
      dim: dimensionId(event.player.dimension),
      player: event.player.name,
    });
  } catch (ignored) {
  }
});

subscribe(world.afterEvents.playerPlaceBlock, function (event) {
  if (!active || !event || !event.player || event.player.name !== ownerName) return;
  try {
    record({
      t: tick(),
      k: "place",
      block: blockId(event.block),
      x: event.block.location.x,
      y: event.block.location.y,
      z: event.block.location.z,
      dim: dimensionId(event.player.dimension),
      player: event.player.name,
    });
  } catch (ignored) {
  }
});

subscribe(world.afterEvents.entitySpawn, function (event) {
  if (!active || !event || !event.entity) return;
  const player = ownerPlayer();
  if (!player) return;
  try {
    if (!rememberNearby(event.entity, player)) return;
    record({
      t: tick(),
      k: "entity_spawn",
      id: String(event.entity.id),
      type: String(event.entity.typeId),
      x: event.entity.location.x,
      y: event.entity.location.y,
      z: event.entity.location.z,
      dim: dimensionId(event.entity.dimension),
    });
  } catch (ignored) {
  }
});

subscribe(world.afterEvents.entityRemove, function (event) {
  if (!active || !event) return;
  if (event.removedEntityId === undefined || event.removedEntityId === null) return;
  const removedId = String(event.removedEntityId);
  if (!removedId) return;
  if (event.typeId === "minecraft:player") return;
  const player = ownerPlayer();
  if (!player) return;
  try {
    const trackedType = nearbyEntityTypes.get(removedId);
    if (trackedType === undefined) return;
    // 1.17.0 EntityRemoveAfterEvent has only removedEntityId and typeId, no location.
    // Keep the optional location guard in case a newer API adds entityLocation.
    if (event.entityLocation && !nearOwner(event.entityLocation, player)) {
      nearbyEntityTypes.delete(removedId);
      return;
    }
    nearbyEntityTypes.delete(removedId);
    record({
      t: tick(),
      k: "entity_remove",
      id: removedId,
      type: String(event.typeId || trackedType),
      dim: dimensionId(player.dimension),
    });
  } catch (ignored) {
  }
});

subscribe(world.afterEvents.entityHurt, function (event) {
  if (!active || !event || !event.hurtEntity) return;
  const player = ownerPlayer();
  if (!player) return;
  try {
    if (!rememberNearby(event.hurtEntity, player)) return;
    record({
      t: tick(),
      k: "entity_hurt",
      id: String(event.hurtEntity.id),
      type: String(event.hurtEntity.typeId),
      damage: event.damage,
      cause: event.damageSource ? String(event.damageSource.cause || "") : "",
      dim: dimensionId(event.hurtEntity.dimension),
    });
  } catch (ignored) {
  }
});

subscribe(world.afterEvents.weatherChange, function (event) {
  if (!active || !event) return;
  const player = ownerPlayer();
  if (!player) return;
  try {
    const playerDimension = dimensionId(player.dimension);
    const eventDimension = event.dimension === undefined || event.dimension === null
      ? "" : String(event.dimension);
    if (eventDimension && playerDimension && eventDimension !== playerDimension) return;
    record({
      t: tick(),
      k: "weather",
      weather: String(event.newWeather),
      previous: event.previousWeather === undefined || event.previousWeather === null
        ? "" : String(event.previousWeather),
      dim: eventDimension || playerDimension,
    });
  } catch (ignored) {
  }
});

subscribe(world.afterEvents.playerLeave, function (event) {
  if (!active || !event) return;
  if (event.playerName !== ownerName) return;
  stopRecording(true);
});

// ------------------------------------------------------------------ storage

function persistedCount() {
  try {
    let count = Number(world.getDynamicProperty("rbr:count") || 0);
    if (!Number.isFinite(count) || count <= 0) return 0;
    count = Math.floor(count);
    return count > PERSIST_CHUNK_LIMIT ? PERSIST_CHUNK_LIMIT : count;
  } catch (ignored) {
    return 0;
  }
}

function clearPersisted() {
  try {
    for (let i = 0; i < PERSIST_CHUNK_LIMIT; i++) {
      world.setDynamicProperty("rbr:c" + i, undefined);
    }
    world.setDynamicProperty("rbr:count", 0);
  } catch (ignored) {
  }
}

function persistTrace(text) {
  try {
    if (text.length > Trace.MAX_PERSIST_CHARS) {
      world.sendMessage(PREFIX + "Trace is too large to save in the world (" + text.length +
        " chars). Use /scriptevent rbr:export before you leave.");
      return false;
    }
    const chunks = Trace.splitChunks(text, Trace.PERSIST_CHUNK_SIZE);
    const oldCount = persistedCount();
    for (let i = 0; i < chunks.length; i++) {
      world.setDynamicProperty("rbr:c" + i, chunks[i]);
    }
    for (let j = chunks.length; j < oldCount; j++) {
      world.setDynamicProperty("rbr:c" + j, undefined);
    }
    world.setDynamicProperty("rbr:count", chunks.length);
    return true;
  } catch (error) {
    world.sendMessage(PREFIX + "Could not save trace: " + error);
    return false;
  }
}

function loadPersisted() {
  try {
    const count = persistedCount();
    if (!count) return null;
    let text = "";
    for (let i = 0; i < count; i++) {
      const part = world.getDynamicProperty("rbr:c" + i);
      if (typeof part !== "string") return null;
      text += part;
    }
    if (text.length === 0 || text.length > Trace.MAX_PERSIST_CHARS) return null;
    return text;
  } catch (ignored) {
    return null;
  }
}

// ------------------------------------------------------------------ recording control

function startRecording() {
  if (active) {
    world.sendMessage(PREFIX + "Already recording. Use /scriptevent rbr:stop first.");
    return;
  }
  const players = allPlayers();
  if (players.length === 0) {
    world.sendMessage(PREFIX + "No player found. Join the world first.");
    return;
  }
  const owner = players[0];
  ownerName = owner.name;
  ownerId = owner.id;
  startTick = system.currentTick;
  limitStopped = false;
  nearbyEntityTypes = new Map();
  nearbyEntities = new Map();
  lastEntitySamples = new Map();
  refreshNearby(owner);
  trace = Trace.createTrace({
    player: ownerName,
    dimension: dimensionId(owner.dimension),
    recordedAtMs: Date.now(),
  });
  Trace.addNote(trace, "recording_started", tick());
  active = true;
  sampleRun = system.runInterval(samplePlayer, SAMPLE_INTERVAL);
  worldRun = system.runInterval(sampleWorld, 20);
  entitySampleRun = system.runInterval(sampleEntities, ENTITY_SAMPLE_INTERVAL);
  samplePlayer();
  sampleEntities();
  world.sendMessage(PREFIX + "Recording started for " + ownerName + ". Sample every " +
    SAMPLE_INTERVAL + " ticks, max " + Trace.MAX_EVENTS + " events.");
}

function stopRecording(save) {
  if (!active) return;
  const wasActive = active;
  active = false;
  if (sampleRun !== null) {
    try {
      system.clearRun(sampleRun);
    } catch (ignored) {
    }
    sampleRun = null;
  }
  if (worldRun !== null) {
    try {
      system.clearRun(worldRun);
    } catch (ignored) {
    }
    worldRun = null;
  }
  if (entitySampleRun !== null) {
    try {
      system.clearRun(entitySampleRun);
    } catch (ignored) {
    }
    entitySampleRun = null;
  }
  nearbyEntityTypes = new Map();
  nearbyEntities = new Map();
  lastEntitySamples = new Map();
  if (!wasActive || trace === null) return;
  if (!limitStopped) Trace.addNote(trace, "recording_stopped", tick());
  const text = Trace.serializeTrace(trace);
  if (save) persistTrace(text);
  world.sendMessage(PREFIX + "Recording stopped: " + trace.events.length + " events, " +
    text.length + " chars. Use /scriptevent rbr:export to copy the trace to chat.");
}

function exportTrace(message) {
  if (trace === null) {
    const saved = loadPersisted();
    let parsed = null;
    if (saved) {
      try {
        parsed = Trace.parseTraceText(saved);
      } catch (ignored) {
        parsed = null;
      }
    }
    if (parsed) {
      trace = parsed;
    } else if (saved !== null || persistedCount() > 0) {
      world.sendMessage(PREFIX + "Saved trace is corrupted and cannot be exported. " +
        "Use /scriptevent rbr:clear to remove it.");
      return;
    }
  }
  if (trace === null) {
    world.sendMessage(PREFIX + "No trace to export. Record first with /scriptevent rbr:start.");
    return;
  }
  const text = Trace.serializeTrace(trace);
  const lines = Trace.chatLines(text);
  const endLine = Trace.CHAT_PREFIX + "END";
  const chunks = lines.length > 0 && lines[lines.length - 1] === endLine
    ? lines.slice(0, lines.length - 1) : lines.slice();
  const total = chunks.length;
  const tokens = String(message || "").trim().split(/\s+/).filter(function (token) {
    return token.length > 0;
  });
  if (tokens.length > 2) {
    world.sendMessage(PREFIX + "Export range: /scriptevent rbr:export [start] [end] (1-based chunk numbers).");
    return;
  }
  let start = 1;
  let end = total;
  if (tokens.length >= 1) {
    const parsedStart = Number(tokens[0]);
    if (!Number.isInteger(parsedStart) || parsedStart < 1) {
      world.sendMessage(PREFIX + "Export range: /scriptevent rbr:export [start] [end] (1-based chunk numbers).");
      return;
    }
    start = parsedStart;
    if (tokens.length === 2) {
      const parsedEnd = Number(tokens[1]);
      if (!Number.isInteger(parsedEnd) || parsedEnd < start) {
        world.sendMessage(PREFIX + "Export range: /scriptevent rbr:export [start] [end] (1-based chunk numbers).");
        return;
      }
      end = Math.min(parsedEnd, total);
    }
  }
  if (total === 0) {
    world.sendMessage(PREFIX + "No trace content to export.");
    return;
  }
  if (start > total) {
    world.sendMessage(PREFIX + "Export range starts after the last chunk (" + total + ").");
    return;
  }
  const everyChunk = start === 1 && end >= total;
  if (!everyChunk) {
    world.sendMessage(PREFIX + "Exporting chunks " + start + "-" + end + " of " + total +
      " for " + trace.events.length + " events.");
  }
  const selected = chunks.slice(start - 1, end);
  let startLines = 0;
  let contLines = 0;
  for (let i = 0; i < selected.length; i++) {
    const line = selected[i];
    world.sendMessage(line);
    if (line.indexOf(Trace.CHAT_CONT_PREFIX) === 0) contLines++;
    else if (line.indexOf(Trace.CHAT_PREFIX) === 0) startLines++;
  }
  const includeEnd = end >= total;
  if (includeEnd) world.sendMessage(endLine);
  const chunkLines = startLines + contLines;
  if (includeEnd && everyChunk) {
    world.sendMessage(PREFIX + "Export sent: " + trace.events.length + " events in " +
      chunkLines + " chat chunks (" + startLines + " " + Trace.CHAT_PREFIX + " lines, " +
      contLines + " " + Trace.CHAT_CONT_PREFIX + " lines, followed by " + endLine +
      "). Copy every line that starts with " + Trace.CHAT_PREFIX + " or " +
      Trace.CHAT_CONT_PREFIX + " into a .rbrtrace file, then import it in Rabbit Replay Studio.");
  } else if (includeEnd) {
    world.sendMessage(PREFIX + "Export sent chunks " + start + "-" + end + " of " + total +
      " (" + startLines + " " + Trace.CHAT_PREFIX + " lines, " + contLines + " " +
      Trace.CHAT_CONT_PREFIX + " lines, followed by " + endLine + ").");
  } else {
    world.sendMessage(PREFIX + "Export sent chunks " + start + "-" + end + " of " + total +
      " (" + startLines + " " + Trace.CHAT_PREFIX + " lines, " + contLines + " " +
      Trace.CHAT_CONT_PREFIX + " lines). Run /scriptevent rbr:export " + (end + 1) + " " +
      total + " for the rest.");
  }
}

function sendStatus() {
  const state = active ? "recording" : "idle";
  if (trace === null) {
    world.sendMessage(PREFIX + "Status: " + state + ", no trace in memory.");
    return;
  }
  const text = Trace.serializeTrace(trace);
  world.sendMessage(PREFIX + "Status: " + state + ", player " + (trace.header.player || "?") +
    ", events " + trace.events.length + ", chars " + text.length + ".");
}

// ------------------------------------------------------------------ playback

function formatPlaybackMs(ms) {
  const total = Math.max(0, Math.floor(ms));
  const seconds = Math.floor(total / 1000);
  const minutes = Math.floor(seconds / 60);
  const rest = seconds % 60;
  const tenths = Math.floor((total % 1000) / 100);
  return minutes + ":" + String(rest).padStart(2, "0") + "." + tenths;
}

function playbackOwner(state) {
  if (!state) return null;
  try {
    const list = allPlayers();
    for (let i = 0; i < list.length; i++) {
      if (list[i].id === state.ownerId) return list[i];
    }
  } catch (ignored) {
  }
  return null;
}

function getDimensionById(id) {
  try {
    if (typeof world.getDimension === "function") {
      return world.getDimension(String(id || "minecraft:overworld"));
    }
  } catch (ignored) {
  }
  return null;
}

function runOwnerCommand(owner, command) {
  if (!owner) return false;
  try {
    if (typeof owner.runCommand === "function") {
      owner.runCommand(command);
      return true;
    }
  } catch (ignored) {
  }
  try {
    if (typeof owner.runCommandAsync === "function") {
      owner.runCommandAsync(command);
      return true;
    }
  } catch (ignored) {
  }
  return false;
}

function disablePlaybackInput(owner) {
  runOwnerCommand(owner, "/inputpermission @s movement disabled");
  runOwnerCommand(owner, "/inputpermission @s camera disabled");
}

function enablePlaybackInput(owner) {
  runOwnerCommand(owner, "/inputpermission @s movement enabled");
  runOwnerCommand(owner, "/inputpermission @s camera enabled");
}

function getWorldTime() {
  try {
    if (typeof world.getTimeOfDay === "function") return world.getTimeOfDay();
  } catch (ignored) {
  }
  return null;
}

function applyWorldTime(timeOfDay) {
  try {
    if (typeof world.setTimeOfDay === "function") {
      world.setTimeOfDay(timeOfDay);
      return true;
    }
  } catch (ignored) {
  }
  try {
    const dimension = getDimensionById("minecraft:overworld");
    if (dimension && typeof dimension.runCommand === "function") {
      dimension.runCommand("/time set " + Math.max(0, Math.floor(timeOfDay)));
      return true;
    }
  } catch (ignored) {
  }
  return false;
}

function clearReplayCamera(state, owner) {
  if (!state) return;
  if (owner) {
    try {
      if (owner.camera && typeof owner.camera.clear === "function") owner.camera.clear();
    } catch (ignored) {
    }
  }
  state.cameraSet = false;
  state.lastFov = null;
}

function applyPlayerPose(owner, pose) {
  if (!owner || !pose) return false;
  try {
    const options = {
      rotation: { x: pose.pitchDegrees, y: pose.yawDegrees },
      keepVelocity: false,
    };
    try {
      const targetDimension = getDimensionById(pose.dim);
      if (targetDimension && owner.dimension && targetDimension.id !== owner.dimension.id) {
        options.dimension = targetDimension;
      }
    } catch (ignored) {
    }
    owner.teleport({ x: pose.x, y: pose.y, z: pose.z }, options);
    return true;
  } catch (ignored) {
    return false;
  }
}

function applyReplayCamera(state, owner, timeMs, playerPose) {
  const mode = state.cameraMode;
  if (mode === "off" || mode === "first_person") {
    if (state.cameraSet) clearReplayCamera(state, owner);
    return;
  }
  let pose = null;
  let fov = null;
  if (mode === "keyframes") {
    const keys = state.data.cameraKeyframes;
    if (keys && keys.length > 0) {
      const sampled = Playback.sampleCameraPath(keys, timeMs);
      if (sampled) {
        pose = {
          x: sampled.x, y: sampled.y, z: sampled.z,
          yawDegrees: sampled.yawDegrees, pitchDegrees: sampled.pitchDegrees,
        };
        fov = sampled.fovDegrees;
      }
    }
  }
  if (!pose) {
    const base = playerPose || Playback.samplePlayerPose(state.data.playerSamples, timeMs);
    if (!base) return;
    pose = {
      x: base.x, y: base.y + 1.62, z: base.z,
      yawDegrees: base.yawDegrees, pitchDegrees: base.pitchDegrees,
    };
  }
  if (!owner || !owner.camera || typeof owner.camera.setCamera !== "function") return;
  try {
    owner.camera.setCamera("minecraft:free", {
      location: { x: pose.x, y: pose.y, z: pose.z },
      rotation: { x: pose.pitchDegrees, y: pose.yawDegrees },
      easeOptions: { easeTime: 0 },
    });
    state.cameraSet = true;
  } catch (error) {
    if (!state.cameraFailed) {
      state.cameraFailed = true;
      world.sendMessage(PREFIX + "Free camera is not available here: " + error);
    }
    return;
  }
  if (fov !== null && fov !== undefined) {
    if (state.lastFov === null || Math.abs(state.lastFov - fov) > 0.1) {
      state.lastFov = fov;
      runOwnerCommand(owner, "/camera @s fov_set " + Number(fov).toFixed(2) + " 0");
    }
  }
}

function blockKey(event) {
  return String(event.dim || "minecraft:overworld") + "|" + event.x + "|" + event.y + "|" + event.z;
}

function applyReplayBlock(state, event) {
  const dimension = getDimensionById(event.dim);
  if (!dimension || typeof dimension.setBlockType !== "function") return;
  const key = blockKey(event);
  if (!state.blockOrigins.has(key)) {
    let original = "minecraft:air";
    try {
      if (typeof dimension.getBlock === "function") {
        const block = dimension.getBlock({ x: event.x, y: event.y, z: event.z });
        if (block && block.typeId) original = String(block.typeId);
      }
    } catch (ignored) {
    }
    state.blockOrigins.set(key, {
      dim: event.dim || "minecraft:overworld",
      x: event.x, y: event.y, z: event.z, type: original,
    });
  }
  const blockType = event.k === "break" ? "minecraft:air" : event.block;
  if (!blockType) return;
  try {
    dimension.setBlockType({ x: event.x, y: event.y, z: event.z }, blockType);
  } catch (ignored) {
  }
}

function spawnReplayEntity(state, event) {
  if (!event.type || event.type === "minecraft:player") return null;
  const dimension = getDimensionById(event.dim);
  if (!dimension || typeof dimension.spawnEntity !== "function") return null;
  try {
    const entity = dimension.spawnEntity(event.type, { x: event.x, y: event.y, z: event.z });
    if (entity) state.spawned.set(event.id, entity);
    return entity;
  } catch (ignored) {
    return null;
  }
}

function applyEntityMove(state, event) {
  let entity = state.spawned.get(event.id);
  if (!entity) {
    entity = spawnReplayEntity(state, event);
    return;
  }
  try {
    if (typeof entity.isValid === "function" && !entity.isValid()) {
      state.spawned.delete(event.id);
      spawnReplayEntity(state, event);
      return;
    }
    entity.teleport({ x: event.x, y: event.y, z: event.z }, {
      rotation: { x: event.pitch, y: event.yaw },
      keepVelocity: false,
    });
  } catch (ignored) {
  }
}

function applyReplayHurt(state, event) {
  const entity = state.spawned.get(event.id);
  if (!entity || !(event.damage > 0)) return;
  try {
    const options = event.cause ? { cause: event.cause } : undefined;
    if (options) entity.applyDamage(event.damage, options);
    else entity.applyDamage(event.damage);
  } catch (ignored) {
    try {
      entity.applyDamage(event.damage);
    } catch (ignoredAgain) {
    }
  }
}

function applyReplayWeather(state, event) {
  const dimension = getDimensionById(event.dim);
  if (!dimension || typeof dimension.runCommand !== "function") return;
  try {
    dimension.runCommand("/weather " + event.weather);
  } catch (ignored) {
  }
}

function applyDiscretePlaybackEvent(state, event) {
  if (event.k === "break" || event.k === "place") {
    applyReplayBlock(state, event);
  } else if (event.k === "entity_spawn") {
    spawnReplayEntity(state, event);
  } else if (event.k === "entity_move") {
    applyEntityMove(state, event);
  } else if (event.k === "entity_hurt") {
    applyReplayHurt(state, event);
  } else if (event.k === "entity_remove") {
    const entity = state.spawned.get(event.id);
    if (entity) {
      try {
        if (typeof entity.remove === "function") entity.remove();
      } catch (ignored) {
      }
      state.spawned.delete(event.id);
    }
  } else if (event.k === "world") {
    if (event.timeOfDay !== undefined) {
      state.timeApplied = true;
      applyWorldTime(event.timeOfDay);
    }
  } else if (event.k === "weather") {
    applyReplayWeather(state, event);
  }
}

function applyPlaybackAt(state, timeMs) {
  const events = state.data.events;
  while (state.cursor < events.length && events[state.cursor].ms <= timeMs) {
    applyDiscretePlaybackEvent(state, events[state.cursor]);
    state.cursor += 1;
  }
  const owner = playbackOwner(state);
  if (!owner) return;
  const pose = Playback.samplePlayerPose(state.data.playerSamples, timeMs);
  if (pose) applyPlayerPose(owner, pose);
  applyReplayCamera(state, owner, timeMs, pose);
}

function restoreAppliedPlaybackState(state) {
  for (const original of state.blockOrigins.values()) {
    try {
      const dimension = getDimensionById(original.dim);
      if (dimension && typeof dimension.setBlockType === "function") {
        dimension.setBlockType({ x: original.x, y: original.y, z: original.z }, original.type);
      }
    } catch (ignored) {
    }
  }
  state.blockOrigins.clear();
  for (const entity of state.spawned.values()) {
    try {
      if (typeof entity.remove === "function") entity.remove();
    } catch (ignored) {
    }
  }
  state.spawned.clear();
  state.cursor = 0;
}

function restorePlaybackWorld(state, restorePlayer, owner) {
  restoreAppliedPlaybackState(state);
  if (owner) {
    clearReplayCamera(state, owner);
    if (restorePlayer) enablePlaybackInput(owner);
  }
  if (state.originalTimeOfDay !== null) {
    applyWorldTime(state.originalTimeOfDay);
  }
}

function startPlayback(message, preferredPlayer) {
  if (playback !== null) {
    if (playback.clock.state === "paused") {
      resumePlayback();
    } else {
      world.sendMessage(PREFIX + "Playback is already running. Use /scriptevent rbr:pause or rbr:seek.");
    }
    return;
  }
  if (active) stopRecording(true);
  let data = null;
  let source = "embedded";
  if (embeddedPlayback !== null) {
    data = embeddedPlayback;
  } else if (embeddedPlaybackError !== null) {
    world.sendMessage(PREFIX + "Playback failed: embedded replay data is damaged: " + embeddedPlaybackError);
    return;
  } else {
    source = "world";
    try {
      let saved = trace !== null ? Trace.serializeTrace(trace) : loadPersisted();
      if (!saved) throw new Error("No trace in memory. Record first or use a playback pack.");
      data = Playback.normalizePlaybackData(Trace.parseTraceText(saved));
    } catch (error) {
      world.sendMessage(PREFIX + "Playback failed: " + (error && error.message ? error.message : error));
      return;
    }
  }
  let owner = preferredPlayer && preferredPlayer.id ? preferredPlayer : null;
  if (!owner) {
    const players = allPlayers();
    if (players.length > 0) owner = players[0];
  }
  if (!owner) {
    world.sendMessage(PREFIX + "No player found. Join the world first.");
    return;
  }
  const tokens = String(message || "").trim().split(/\s+/).filter(function (token) {
    return token.length > 0;
  });
  let startMs = data.options.startMs;
  let speed = data.options.speed;
  let cameraMode = data.options.cameraMode;
  if (tokens.length >= 1 && Number.isFinite(Number(tokens[0]))) startMs = Number(tokens[0]);
  if (tokens.length >= 2 && Number.isFinite(Number(tokens[1]))) speed = Number(tokens[1]);
  if (tokens.length >= 3 && Playback.CAMERA_MODES.indexOf(tokens[2].toLowerCase()) >= 0) {
    cameraMode = tokens[2].toLowerCase();
  }
  const state = {
    data: data,
    source: source,
    ownerId: owner.id,
    clock: new Playback.PlaybackClock(data.durationMs, { startMs: startMs, speed: speed }),
    run: null,
    cursor: 0,
    spawned: new Map(),
    blockOrigins: new Map(),
    cameraMode: cameraMode,
    cameraSet: false,
    cameraFailed: false,
    lastFov: null,
    originalTimeOfDay: getWorldTime(),
  };
  playback = state;
  disablePlaybackInput(owner);
  state.clock.play();
  applyPlaybackAt(state, state.clock.positionMs);
  state.run = system.runInterval(playbackTick, 1);
  world.sendMessage(PREFIX + "Playback started: " + data.events.length + " events, " +
    formatPlaybackMs(data.durationMs) + ", speed " + state.clock.speed + "x, camera " +
    state.cameraMode + ". Commands: rbr:pause | rbr:resume | rbr:seek <ms> | rbr:speed <x> | " +
    "rbr:camera <first_person|free|keyframes|off> | rbr:stop.");
}

function pausePlayback() {
  if (playback === null) {
    world.sendMessage(PREFIX + "Nothing is playing. Use /scriptevent rbr:play first.");
    return;
  }
  if (playback.clock.state === "paused") {
    world.sendMessage(PREFIX + "Playback is already paused.");
    return;
  }
  playback.clock.pause();
  world.sendMessage(PREFIX + "Playback paused at " + formatPlaybackMs(playback.clock.positionMs) + ".");
}

function resumePlayback() {
  if (playback === null) {
    world.sendMessage(PREFIX + "Nothing is playing. Use /scriptevent rbr:play first.");
    return;
  }
  if (playback.clock.positionMs >= playback.clock.durationMs) {
    restoreAppliedPlaybackState(playback);
    clearReplayCamera(playback, playbackOwner(playback));
    playback.clock.seekTo(0);
  }
  if (playback.clock.resume()) {
    world.sendMessage(PREFIX + "Playback resumed at " + formatPlaybackMs(playback.clock.positionMs) +
      ", speed " + playback.clock.speed + "x.");
  }
}

function seekPlayback(message) {
  if (playback === null) {
    world.sendMessage(PREFIX + "Nothing is playing. Use /scriptevent rbr:play first.");
    return;
  }
  const token = String(message || "").trim().split(/\s+/)[0];
  const targetInput = Number(token);
  if (!token || !Number.isFinite(targetInput)) {
    world.sendMessage(PREFIX + "Seek usage: /scriptevent rbr:seek <milliseconds>");
    return;
  }
  restoreAppliedPlaybackState(playback);
  const owner = playbackOwner(playback);
  clearReplayCamera(playback, owner);
  const target = playback.clock.seekTo(targetInput);
  applyPlaybackAt(playback, target);
  world.sendMessage(PREFIX + "Playback seek: " + formatPlaybackMs(target) + " / " +
    formatPlaybackMs(playback.data.durationMs) + ", speed " + playback.clock.speed + "x.");
}

function setPlaybackSpeed(message) {
  if (playback === null) {
    world.sendMessage(PREFIX + "Nothing is playing. Use /scriptevent rbr:play first.");
    return;
  }
  const token = String(message || "").trim().split(/\s+/)[0];
  const value = Number(token);
  if (!token || !Number.isFinite(value)) {
    world.sendMessage(PREFIX + "Speed usage: /scriptevent rbr:speed <0.25-4>");
    return;
  }
  playback.clock.setSpeed(value);
  world.sendMessage(PREFIX + "Playback speed: " + playback.clock.speed + "x.");
}

function setPlaybackCamera(message) {
  if (playback === null) {
    world.sendMessage(PREFIX + "Nothing is playing. Use /scriptevent rbr:play first.");
    return;
  }
  const mode = String(message || "").trim().toLowerCase().split(/\s+/)[0];
  if (Playback.CAMERA_MODES.indexOf(mode) < 0) {
    world.sendMessage(PREFIX + "Camera usage: /scriptevent rbr:camera <first_person|free|keyframes|off>");
    return;
  }
  playback.cameraMode = mode;
  const owner = playbackOwner(playback);
  clearReplayCamera(playback, owner);
  applyPlaybackAt(playback, playback.clock.positionMs);
  world.sendMessage(PREFIX + "Playback camera: " + mode + ".");
}

function sendPlaybackStatus() {
  if (playback === null) {
    world.sendMessage(PREFIX + "Playback state: idle.");
    return;
  }
  const status = playback.clock.status();
  world.sendMessage(PREFIX + "Playback state: " + status.state + ", position " +
    formatPlaybackMs(status.positionMs) + " / " + formatPlaybackMs(status.durationMs) +
    ", speed " + status.speed + "x, events " + playback.data.events.length +
    ", camera " + playback.cameraMode + ", source " + playback.source + ".");
}

function stopPlayback(announce, reason) {
  if (playback === null) return false;
  const state = playback;
  playback = null;
  if (state.run !== null) {
    try {
      system.clearRun(state.run);
    } catch (ignored) {
    }
    state.run = null;
  }
  restorePlaybackWorld(state, true, playbackOwner(state));
  if (announce) world.sendMessage(PREFIX + (reason || "Playback stopped."));
  return true;
}

function playbackTick() {
  if (playback === null) return;
  if (playback.clock.state !== "playing") return;
  const owner = playbackOwner(playback);
  if (!owner) {
    stopPlayback(true, "Playback stopped: player left the world.");
    return;
  }
  const step = playback.clock.advance(Playback.MS_PER_TICK);
  applyPlaybackAt(playback, step.toMs);
  if (step.ended) {
    world.sendMessage(PREFIX + "Playback finished at " + formatPlaybackMs(step.toMs) +
      ". Use /scriptevent rbr:stop to restore the world, or rbr:seek / rbr:play to replay.");
  }
}

// Auto-start an embedded Rabbit Client playback pack on the first player spawn.
subscribe(world.afterEvents.playerSpawn, function (event) {
  if (!event || !event.initialSpawn || playbackAutoStarted) return;
  if (embeddedPlayback === null) {
    if (embeddedPlaybackError !== null) {
      playbackAutoStarted = true;
      world.sendMessage(PREFIX + "Playback pack has damaged data: " + embeddedPlaybackError);
    }
    return;
  }
  if (!embeddedPlayback.options.autoPlay) return;
  playbackAutoStarted = true;
  try {
    startPlayback("", event.player);
  } catch (error) {
    world.sendMessage(PREFIX + "Playback failed: " + error);
  }
});

// ------------------------------------------------------------------ commands

subscribe(system.afterEvents.scriptEventReceive, function (event) {
  if (!event || !event.id || event.id.indexOf("rbr:") !== 0) return;
  const command = event.id.slice(4).toLowerCase();
  try {
    if (command === "start") {
      if (playback !== null) stopPlayback(false);
      startRecording();
    } else if (command === "stop") {
      if (playback !== null) {
        stopPlayback(true, "Playback stopped. Spawned entities, blocks and input restored.");
      } else if (!active) {
        world.sendMessage(PREFIX + "Not recording.");
      } else {
        stopRecording(true);
      }
    } else if (command === "status") {
      sendStatus();
    } else if (command === "export") {
      exportTrace(event.message);
    } else if (command === "play") {
      startPlayback(event.message);
    } else if (command === "pause") {
      pausePlayback();
    } else if (command === "resume") {
      resumePlayback();
    } else if (command === "seek") {
      seekPlayback(event.message);
    } else if (command === "speed") {
      setPlaybackSpeed(event.message);
    } else if (command === "camera") {
      setPlaybackCamera(event.message);
    } else if (command === "playinfo") {
      sendPlaybackStatus();
    } else if (command === "clear") {
      if (playback !== null) stopPlayback(false);
      if (active) stopRecording(false);
      trace = null;
      nearbyEntityTypes = new Map();
      nearbyEntities = new Map();
      lastEntitySamples = new Map();
      clearPersisted();
      world.sendMessage(PREFIX + "Trace cleared.");
    } else if (command === "help") {
      world.sendMessage(PREFIX + "Record: /scriptevent rbr:start | stop | status | export [start] [end] | clear. " +
        "Play: /scriptevent rbr:play [startMs] [speed] [camera] | pause | resume | seek <ms> | " +
        "speed <x> | camera <first_person|free|keyframes|off> | playinfo | stop.");
    }
  } catch (error) {
    world.sendMessage(PREFIX + "Command failed: " + error);
  }
});

// After a world reload, keep the saved trace available for export and status.
try {
  const savedTrace = loadPersisted();
  if (savedTrace) trace = Trace.parseTraceText(savedTrace);
} catch (ignored) {
}
