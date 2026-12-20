/**
 * Rabbit Replay add-on trace format, version 1 (RBRTRACE1).
 *
 * Pure data logic only. No Minecraft imports, so this file can be tested with Node.
 *
 * Wire format (text, one JSON object per line):
 *   line 1: header object {"format":"RBRTRACE1", ...}
 *   next:   one event object per line, e.g. {"t":12,"k":"player","x":0,"y":64,"z":0,...}
 *
 * "t" is a game tick from the recording start (20 ticks per second).
 * "k" is the event kind:
 *   player        sampled player pose (x, y, z, yaw, pitch, dim, vx, vy, vz, slot)
 *   break         block broken by the recording player
 *   place         block placed by the recording player
 *   entity_spawn  entity spawned near the recording player
 *   entity_remove entity removed near the recording player
 *   entity_hurt   entity hurt near the recording player
 *   world         world time sample
 *   note          recorder marker (start/stop/limit)
 */

export const MAGIC = "RBRTRACE1";
export const ADDON_VERSION = "1.0.0";
export const MODULE_VERSION = "1.17.0";
export const TICKS_PER_SECOND = 20;
export const SAMPLE_INTERVAL_TICKS = 2;
export const MAX_EVENTS = 6000;
export const CHAT_PREFIX = "RBR|";
export const CHAT_CONT_PREFIX = "RBR+|";
export const CHAT_CHUNK_SIZE = 200;
export const PERSIST_CHUNK_SIZE = 28000;
export const MAX_PERSIST_CHARS = 400000;

export function createTrace(meta) {
  const info = meta || {};
  return {
    header: {
      format: MAGIC,
      addonVersion: ADDON_VERSION,
      moduleVersion: MODULE_VERSION,
      minecraftVersion: info.minecraftVersion || "",
      world: info.world || "",
      player: info.player || "",
      dimension: info.dimension || "",
      recordedAtMs: info.recordedAtMs || 0,
      tickRate: TICKS_PER_SECOND,
      sampleIntervalTicks: SAMPLE_INTERVAL_TICKS,
    },
    events: [],
  };
}

export function addEvent(trace, event) {
  if (!trace || trace.events.length >= MAX_EVENTS) return false;
  trace.events.push(event);
  return true;
}

/** Appends one recorder note. A note may go one past MAX_EVENTS so a full trace still says why it stopped. */
export function addNote(trace, note, tick) {
  if (!trace) return;
  const last = trace.events[trace.events.length - 1];
  if (last && last.k === "note" && last.note === note) return;
  trace.events.push({ t: Math.max(0, tick | 0), k: "note", note: note });
}

export function serializeTrace(trace) {
  const lines = [JSON.stringify(trace.header)];
  for (const event of trace.events) lines.push(JSON.stringify(event));
  return lines.join("\n");
}

export function splitChunks(text, size) {
  const chunkSize = size > 0 ? size : 200;
  const chunks = [];
  for (let i = 0; i < text.length; i += chunkSize) {
    chunks.push(text.slice(i, i + chunkSize));
  }
  return chunks;
}

/**
 * Builds chat lines for `/scriptevent rbr:export`. No chat line contains a newline.
 * "RBR|" starts a trace line, "RBR+|" continues a long trace line, and "RBR|END" ends it.
 */
export function chatLines(text) {
  const lines = [];
  for (const sourceLine of String(text || "").split(/\r?\n/)) {
    if (sourceLine.length === 0) continue;
    const chunks = splitChunks(sourceLine, CHAT_CHUNK_SIZE);
    for (let i = 0; i < chunks.length; i++) {
      lines.push((i === 0 ? CHAT_PREFIX : CHAT_CONT_PREFIX) + chunks[i]);
    }
  }
  lines.push(CHAT_PREFIX + "END");
  return lines;
}

/**
 * Rebuilds the trace text from copied chat lines. Accepts extra text before a chunk prefix
 * (for example a chat timestamp). Stops at "RBR|END".
 */
export function joinExportLines(lines) {
  let out = "";
  for (const raw of lines || []) {
    const text = String(raw).trim();
    const contIndex = text.indexOf(CHAT_CONT_PREFIX);
    if (contIndex >= 0) {
      out += text.slice(contIndex + CHAT_CONT_PREFIX.length);
      continue;
    }
    const index = text.indexOf(CHAT_PREFIX);
    if (index < 0) continue;
    const chunk = text.slice(index + CHAT_PREFIX.length);
    if (chunk === "END") break;
    if (out.length > 0) out += "\n";
    out += chunk;
  }
  return out.trim();
}

export function parseTraceText(text) {
  const lines = String(text || "")
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((line) => line.length > 0);
  if (lines.length === 0) throw new Error("Trace is empty");
  const header = JSON.parse(lines[0]);
  if (!header || header.format !== MAGIC) {
    throw new Error("Not a Rabbit add-on trace (missing RBRTRACE1 header)");
  }
  const events = [];
  for (let i = 1; i < lines.length; i++) {
    events.push(JSON.parse(lines[i]));
  }
  return { header: header, events: events };
}
