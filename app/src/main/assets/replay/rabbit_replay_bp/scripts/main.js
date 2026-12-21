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

const SAMPLE_INTERVAL = Trace.SAMPLE_INTERVAL_TICKS;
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
let limitStopped = false;
// Entity id -> typeId for entities seen within ENTITY_RADIUS of the owner.
// EntityRemoveAfterEvent has no location in @minecraft/server 1.17.0, so removals are
// filtered by this tracked id set instead of guessing a position.
let nearbyEntityTypes = new Map();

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
    for (let i = 0; i < found.length; i++) {
      try {
        const entity = found[i];
        if (!entity || entity.typeId === "minecraft:player") continue;
        if (!nearOwner(entity.location, player)) continue;
        const id = String(entity.id);
        if (id) seen.set(id, String(entity.typeId));
      } catch (ignored) {
      }
    }
    nearbyEntityTypes = seen;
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
    record(event);
  } catch (ignored) {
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
  samplePlayer();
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
  nearbyEntityTypes = new Map();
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

// ------------------------------------------------------------------ commands

subscribe(system.afterEvents.scriptEventReceive, function (event) {
  if (!event || !event.id || event.id.indexOf("rbr:") !== 0) return;
  const command = event.id.slice(4).toLowerCase();
  try {
    if (command === "start") {
      startRecording();
    } else if (command === "stop") {
      if (!active) {
        world.sendMessage(PREFIX + "Not recording.");
      } else {
        stopRecording(true);
      }
    } else if (command === "status") {
      sendStatus();
    } else if (command === "export") {
      exportTrace(event.message);
    } else if (command === "clear") {
      if (active) stopRecording(false);
      trace = null;
      nearbyEntityTypes = new Map();
      clearPersisted();
      world.sendMessage(PREFIX + "Trace cleared.");
    } else if (command === "help") {
      world.sendMessage(PREFIX + "Commands: /scriptevent rbr:start | stop | status | export [start] [end] | clear");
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
