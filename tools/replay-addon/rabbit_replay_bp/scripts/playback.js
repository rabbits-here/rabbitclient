/**
 * Rabbit Replay playback core (pure data logic, no Minecraft imports).
 *
 * Turns a recorded trace (or a Rabbit Client embedded playback data object) into a
 * deterministic timeline that Minecraft script code can apply tick by tick.
 * Supported playback kinds: player, break, place, entity_spawn, entity_move,
 * entity_remove, entity_hurt, world, weather, note.
 *
 * Minecraft Playback Data format (RBRPLAY1):
 * {
 *   format: "RBRPLAY1",
 *   header: {...},
 *   events: [{ms: 0, k: "player", x, y, z, yaw, pitch, ...}, ...],
 *   cameraKeyframes: [{timeMs, x, y, z, yawDegrees, pitchDegrees, fovDegrees, interpolation}],
 *   options: {startMs, speed, cameraMode, autoPlay}
 * }
 * Raw recorder traces ({header, events:[{t, k, ...}]}) are also accepted. Tick t = 50 ms.
 */

export const PLAYBACK_FORMAT = "RBRPLAY1";
export const TICKS_PER_SECOND = 20;
export const MS_PER_TICK = 1000 / TICKS_PER_SECOND;
export const SPEED_MIN = 0.1;
export const SPEED_MAX = 8;
export const FOV_MIN = 30;
export const FOV_MAX = 120;
export const CAMERA_MODES = ["first_person", "free", "keyframes", "off"];
export const SUPPORTED_KINDS = new Set([
  "player",
  "break",
  "place",
  "entity_spawn",
  "entity_move",
  "entity_remove",
  "entity_hurt",
  "world",
  "weather",
  "note",
]);

function finite(value, fallback) {
  const number = Number(value);
  return Number.isFinite(number) ? number : fallback;
}

function clamp(value, minimum, maximum) {
  return Math.min(maximum, Math.max(minimum, value));
}

function cleanCoordinate(value) {
  return clamp(finite(value, 0), -30000000, 30000000);
}

function cleanRotation(value) {
  return clamp(finite(value, 0), -360, 360);
}

function cleanPitch(value) {
  return clamp(finite(value, 0), -90, 90);
}

function cleanDimension(value, fallback) {
  const text = typeof value === "string" ? value.trim() : "";
  return text.length > 0 ? text : (fallback || "minecraft:overworld");
}

function cleanBlock(value) {
  const text = typeof value === "string" ? value.trim() : "";
  if (!text || !/^[A-Za-z0-9_.:-]+$/.test(text) || text === "unknown") return "";
  return text;
}

function normalizeEvent(raw, headerDimension, skippedCounter) {
  if (!raw || typeof raw !== "object") {
    skippedCounter.count += 1;
    return null;
  }
  const kind = typeof raw.k === "string" ? raw.k : "";
  if (!SUPPORTED_KINDS.has(kind)) {
    skippedCounter.count += 1;
    return null;
  }
  let ms;
  if (raw.ms !== undefined && Number.isFinite(Number(raw.ms))) {
    ms = Math.max(0, Number(raw.ms));
  } else if (raw.t !== undefined && Number.isFinite(Number(raw.t))) {
    ms = Math.max(0, Number(raw.t) * MS_PER_TICK);
  } else {
    skippedCounter.count += 1;
    return null;
  }

  const event = { ms: ms, k: kind };
  const dimension = cleanDimension(raw.dim, headerDimension);
  if (kind === "player") {
    event.x = cleanCoordinate(raw.x);
    event.y = cleanCoordinate(raw.y);
    event.z = cleanCoordinate(raw.z);
    event.yaw = cleanRotation(raw.yaw);
    event.pitch = cleanPitch(raw.pitch);
    event.dim = dimension;
    if (Number.isFinite(Number(raw.slot))) event.slot = clamp(Math.floor(Number(raw.slot)), 0, 8);
    for (const flag of ["onGround", "jumping", "falling", "sprinting", "sneaking", "swimming", "gliding"]) {
      if (typeof raw[flag] === "boolean") event[flag] = raw[flag];
    }
    return event;
  }
  if (kind === "break" || kind === "place") {
    event.x = Math.floor(cleanCoordinate(raw.x));
    event.y = Math.floor(cleanCoordinate(raw.y));
    event.z = Math.floor(cleanCoordinate(raw.z));
    event.dim = dimension;
    const block = cleanBlock(raw.block);
    if (block) event.block = block;
    return event;
  }
  if (kind === "entity_spawn" || kind === "entity_move" || kind === "entity_remove" || kind === "entity_hurt") {
    const id = raw.id === undefined || raw.id === null ? "" : String(raw.id);
    if (!id) {
      skippedCounter.count += 1;
      return null;
    }
    event.id = id;
    event.type = cleanBlock(raw.type) || "";
    event.dim = dimension;
    if (kind === "entity_spawn" || kind === "entity_move") {
      event.x = cleanCoordinate(raw.x);
      event.y = cleanCoordinate(raw.y);
      event.z = cleanCoordinate(raw.z);
      event.yaw = cleanRotation(raw.yaw);
      event.pitch = cleanPitch(raw.pitch);
      if (event.type === "minecraft:player" || !event.type) {
        if (kind === "entity_move") event.type = "";
      }
    }
    if (kind === "entity_hurt") {
      event.damage = Math.max(0, finite(raw.damage, 0));
      event.cause = typeof raw.cause === "string" ? raw.cause : "";
    }
    return event;
  }
  if (kind === "world") {
    if (Number.isFinite(Number(raw.timeOfDay))) event.timeOfDay = clamp(finite(raw.timeOfDay, 0), 0, 24000);
    event.dim = dimension;
    return event;
  }
  if (kind === "weather") {
    const weather = typeof raw.weather === "string" ? raw.weather.trim().toLowerCase() : "";
    if (weather !== "clear" && weather !== "rain" && weather !== "thunder") {
      skippedCounter.count += 1;
      return null;
    }
    event.weather = weather;
    event.dim = dimension;
    return event;
  }
  if (kind === "note") {
    event.note = typeof raw.note === "string" ? raw.note : "";
    return event;
  }
  skippedCounter.count += 1;
  return null;
}

function normalizeKeyframes(raw) {
  if (!Array.isArray(raw)) return [];
  const byTime = new Map();
  for (const item of raw) {
    if (!item || typeof item !== "object") continue;
    const time = Number(item.timeMs);
    if (!Number.isFinite(time) || time < 0) continue;
    const key = {
      timeMs: Math.round(time),
      x: cleanCoordinate(item.x),
      y: cleanCoordinate(item.y),
      z: cleanCoordinate(item.z),
      yawDegrees: cleanRotation(item.yawDegrees),
      pitchDegrees: cleanPitch(item.pitchDegrees),
      fovDegrees: clamp(finite(item.fovDegrees, 70), FOV_MIN, FOV_MAX),
      interpolation: item.interpolation === "LINEAR" || item.interpolation === "linear" ? "linear" : "smoothstep",
    };
    byTime.set(key.timeMs, key);
  }
  return Array.from(byTime.values()).sort((a, b) => a.timeMs - b.timeMs);
}

/** Validates and normalizes embedded playback data or a raw recorder trace. */
export function normalizePlaybackData(raw, defaults) {
  const fallback = defaults || {};
  if (!raw || typeof raw !== "object") {
    throw new Error("Playback data is missing or not an object");
  }
  let header;
  let rawEvents;
  let rawKeyframes;
  let rawOptions;
  if (raw.format === PLAYBACK_FORMAT) {
    header = raw.header || {};
    rawEvents = raw.events;
    rawKeyframes = raw.cameraKeyframes;
    rawOptions = raw.options || {};
  } else if (raw.format === "RBRTRACE1" || (raw.header && Array.isArray(raw.events))) {
    header = raw.header || {};
    if (header.format && header.format !== "RBRTRACE1") {
      throw new Error("Unsupported trace format: " + header.format);
    }
    rawEvents = raw.events;
    rawKeyframes = raw.cameraKeyframes;
    rawOptions = raw.options || {};
  } else {
    throw new Error("Unsupported playback data format");
  }
  if (!Array.isArray(rawEvents) || rawEvents.length === 0) {
    throw new Error("Playback data has no events");
  }
  const headerDimension = cleanDimension(header.dimension, "minecraft:overworld");
  const skipped = { count: 0 };
  const events = [];
  for (let i = 0; i < rawEvents.length; i++) {
    const event = normalizeEvent(rawEvents[i], headerDimension, skipped);
    if (event) events.push({ ...event, _order: i });
  }
  if (events.length === 0) {
    throw new Error("Playback data has no supported events");
  }
  events.sort((a, b) => a.ms - b.ms || a._order - b._order);
  for (const event of events) delete event._order;

  const options = rawOptions || {};
  const cameraMode = CAMERA_MODES.includes(options.cameraMode) ? options.cameraMode : "first_person";
  const normalizedOptions = {
    startMs: Math.max(0, finite(options.startMs, fallback.startMs === undefined ? 0 : fallback.startMs)),
    speed: clamp(finite(options.speed, fallback.speed === undefined ? 1 : fallback.speed), SPEED_MIN, SPEED_MAX),
    cameraMode,
    autoPlay: options.autoPlay === undefined
      ? (fallback.autoPlay === undefined ? false : !!fallback.autoPlay)
      : !!options.autoPlay,
  };
  const keyframes = normalizeKeyframes(rawKeyframes !== undefined ? rawKeyframes : fallback.cameraKeyframes);
  const lastEventMs = events[events.length - 1].ms;
  const headerDuration = finite(header.durationMs, 0);
  const durationMs = Math.max(lastEventMs, headerDuration, normalizedOptions.startMs);
  return {
    format: PLAYBACK_FORMAT,
    header,
    events,
    playerSamples: events.filter((event) => event.k === "player"),
    cameraKeyframes: keyframes,
    options: normalizedOptions,
    durationMs,
    skippedEvents: skipped.count,
  };
}

/** Interpolates a player pose from recorded player samples at [timeMs]. */
export function samplePlayerPose(samples, timeMs) {
  if (!samples || samples.length === 0) return null;
  const time = Math.max(0, Number(timeMs) || 0);
  if (time <= samples[0].ms) return poseFromPlayer(samples[0]);
  const last = samples[samples.length - 1];
  if (time >= last.ms) return poseFromPlayer(last);

  let low = 0;
  let high = samples.length - 1;
  while (low + 1 < high) {
    const mid = (low + high) >> 1;
    if (samples[mid].ms <= time) low = mid;
    else high = mid;
  }
  const left = samples[low];
  const right = samples[high];
  const span = Math.max(1, right.ms - left.ms);
  const t = clamp((time - left.ms) / span, 0, 1);
  return {
    x: left.x + (right.x - left.x) * t,
    y: left.y + (right.y - left.y) * t,
    z: left.z + (right.z - left.z) * t,
    yawDegrees: lerpAngle(left.yaw, right.yaw, t),
    pitchDegrees: clamp(left.pitch + (right.pitch - left.pitch) * t, -90, 90),
    dim: left.dim || right.dim || "minecraft:overworld",
  };
}

function poseFromPlayer(sample) {
  return {
    x: sample.x,
    y: sample.y,
    z: sample.z,
    yawDegrees: sample.yaw,
    pitchDegrees: sample.pitch,
    dim: sample.dim || "minecraft:overworld",
  };
}

function lerpAngle(a, b, t) {
  const delta = ((b - a + 540) % 360) - 180;
  return clamp(a + delta * t, -180, 180);
}

/** Samples the camera keyframe path. Matches Rabbit Studio's camera interpolation. */
export function sampleCameraPath(keyframes, timeMs) {
  if (!keyframes || keyframes.length === 0) return null;
  const time = Math.max(0, Number(timeMs) || 0);
  const first = keyframes[0];
  const last = keyframes[keyframes.length - 1];
  if (time <= first.timeMs) return poseFromKey(first);
  if (time >= last.timeMs) return poseFromKey(last);
  let rightIndex = -1;
  for (let i = 1; i < keyframes.length; i++) {
    if (keyframes[i].timeMs >= time) {
      rightIndex = i;
      break;
    }
  }
  if (rightIndex <= 0) return poseFromKey(first);
  const left = keyframes[rightIndex - 1];
  const right = keyframes[rightIndex];
  const span = Math.max(1, right.timeMs - left.timeMs);
  let t = clamp((time - left.timeMs) / span, 0, 1);
  if (left.interpolation === "smoothstep") t = t * t * (3 - 2 * t);
  return {
    x: left.x + (right.x - left.x) * t,
    y: left.y + (right.y - left.y) * t,
    z: left.z + (right.z - left.z) * t,
    yawDegrees: lerpAngle(left.yawDegrees, right.yawDegrees, t),
    pitchDegrees: clamp(left.pitchDegrees + (right.pitchDegrees - left.pitchDegrees) * t, -90, 90),
    fovDegrees: clamp(left.fovDegrees + (right.fovDegrees - left.fovDegrees) * t, FOV_MIN, FOV_MAX),
  };
}

function poseFromKey(key) {
  return {
    x: key.x,
    y: key.y,
    z: key.z,
    yawDegrees: key.yawDegrees,
    pitchDegrees: key.pitchDegrees,
    fovDegrees: key.fovDegrees,
  };
}

/** Transport clock for tick-driven playback. One game tick advances 50 ms * speed. */
export class PlaybackClock {
  constructor(durationMs, options) {
    const opts = options || {};
    this.durationMs = Math.max(0, finite(durationMs, 0));
    this.positionMs = clamp(finite(opts.startMs, 0), 0, this.durationMs);
    this.speed = clamp(finite(opts.speed, 1), SPEED_MIN, SPEED_MAX);
    this.state = this.durationMs > 0 ? "paused" : "ready";
  }

  status() {
    return { state: this.state, positionMs: this.positionMs, durationMs: this.durationMs, speed: this.speed };
  }

  play() {
    if (this.durationMs <= 0) return false;
    if (this.positionMs >= this.durationMs) this.positionMs = 0;
    this.state = "playing";
    return true;
  }

  pause() {
    if (this.state === "playing") this.state = "paused";
    return true;
  }

  resume() {
    if (this.state === "paused" || this.state === "ready") return this.play();
    return this.state === "playing";
  }

  stop() {
    this.positionMs = 0;
    this.state = this.durationMs > 0 ? "paused" : "ready";
    return true;
  }

  seekTo(timeMs) {
    this.positionMs = clamp(finite(timeMs, 0), 0, this.durationMs);
    if (this.durationMs <= 0) this.state = "ready";
    return this.positionMs;
  }

  setSpeed(value) {
    const number = Number(value);
    if (!Number.isFinite(number)) return false;
    this.speed = clamp(number, SPEED_MIN, SPEED_MAX);
    return true;
  }

  advance(realElapsedMs) {
    const elapsed = Math.max(0, finite(realElapsedMs, 0));
    const before = this.positionMs;
    if (this.state !== "playing" || elapsed <= 0) return { fromMs: before, toMs: before, ended: false };
    const target = Math.min(this.durationMs, before + elapsed * this.speed);
    this.positionMs = target;
    const ended = target >= this.durationMs;
    if (ended) this.state = "paused";
    return { fromMs: before, toMs: target, ended };
  }
}

export function describeEvents(events) {
  const counts = {};
  for (const event of events || []) counts[event.k] = (counts[event.k] || 0) + 1;
  return counts;
}
