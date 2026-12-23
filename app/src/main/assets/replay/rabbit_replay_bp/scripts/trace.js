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
 *   player        sampled player pose (x, y, z, yaw, pitch, dim, vx, vy, vz, slot, movement flags)
 *   break         block broken by the recording player
 *   place         block placed by the recording player
 *   entity_spawn  entity spawned near the recording player
 *   entity_move   sampled movement of a nearby entity
 *   entity_remove entity removed near the recording player
 *   entity_hurt   entity hurt near the recording player
 *   world         world time sample
 *   weather       weather change
 *   note          recorder marker (start/stop/limit)
 */

export const MAGIC = "RBRTRACE1";
export const ADDON_VERSION = "1.1.0";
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

export const CHAT_SEQ_PATTERN = /^(\d+)\/(\d+)\|/;
export const MAX_CHAT_CHUNKS = 100000;

function parseChatLine(raw) {
  const text = String(raw).trim();
  const contIndex = text.indexOf(CHAT_CONT_PREFIX);
  if (contIndex >= 0) {
    return { start: false, payload: text.slice(contIndex + CHAT_CONT_PREFIX.length) };
  }
  const index = text.indexOf(CHAT_PREFIX);
  if (index < 0) return null;
  return { start: true, payload: text.slice(index + CHAT_PREFIX.length) };
}

function formatMissingChunks(missing) {
  const ranges = [];
  let start = missing[0];
  let previous = start;
  for (let i = 1; i < missing.length; i++) {
    const value = missing[i];
    if (value === previous + 1) {
      previous = value;
      continue;
    }
    ranges.push(start === previous ? String(start) : start + "-" + previous);
    start = value;
    previous = value;
  }
  ranges.push(start === previous ? String(start) : start + "-" + previous);
  return ranges.join(", ");
}

/**
 * Builds chat lines for `/scriptevent rbr:export`. No chat line contains a newline.
 * "RBR|" starts a trace line, "RBR+|" continues a long trace line, and "RBR|END" ends it.
 * Every data chunk carries its 1-based chunk number and the total chunk count:
 * `RBR|<seq>/<total>|<chunk>` or `RBR+|<seq>/<total>|<chunk>`. This lets the importer
 * find missing chunks, duplicated pages and out-of-order copy-paste.
 */
export function chatLines(text) {
  const data = [];
  for (const sourceLine of String(text || "").split(/\r?\n/)) {
    if (sourceLine.length === 0) continue;
    const chunks = splitChunks(sourceLine, CHAT_CHUNK_SIZE);
    for (let i = 0; i < chunks.length; i++) {
      data.push({ start: i === 0, chunk: chunks[i] });
    }
  }
  const total = data.length;
  const lines = data.map((item, index) =>
    (item.start ? CHAT_PREFIX : CHAT_CONT_PREFIX) + (index + 1) + "/" + total + "|" + item.chunk);
  lines.push(CHAT_PREFIX + "END");
  return lines;
}

/**
 * Rebuilds the trace text from copied chat lines. Accepts extra text before a chunk prefix
 * (for example a chat timestamp). Stops at "RBR|END".
 *
 * Numbered chunks are collected by number, so exact duplicates are ignored, out-of-order
 * pages are sorted, missing chunks throw a clear error, and conflicting duplicates throw.
 * Legacy unnumbered `RBR|` / `RBR+|` exports are still accepted.
 */
export function joinExportLines(lines) {
  const sequenced = new Map();
  let total = null;
  let sawSequenced = false;
  let sawLegacy = false;
  let legacyOut = "";
  let legacyLineStarted = false;
  for (const raw of lines || []) {
    const parsed = parseChatLine(raw);
    if (!parsed) continue;
    if (parsed.payload === "END") {
      // Legacy exports stop at END. Numbered pages can be copied in any order, so a final
      // page's END marker must not hide an earlier page pasted after it.
      if (sawLegacy && !sawSequenced) break;
      continue;
    }
    const match = CHAT_SEQ_PATTERN.exec(parsed.payload);
    if (match) {
      if (sawLegacy) throw new Error("Mixed numbered and legacy chat export lines");
      sawSequenced = true;
      const seq = Number(match[1]);
      const count = Number(match[2]);
      if (!Number.isInteger(seq) || !Number.isInteger(count) || seq < 1 || count < 1 ||
          seq > count || count > MAX_CHAT_CHUNKS) {
        throw new Error("Invalid chat chunk number in export line");
      }
      if (total === null) total = count;
      else if (total !== count) throw new Error("Chat lines come from different exports");
      const chunk = parsed.payload.slice(match[0].length);
      const previous = sequenced.get(seq);
      if (previous) {
        if (previous.start === parsed.start && previous.chunk === chunk) continue;
        throw new Error("Duplicate chat chunk " + seq + " has different data");
      }
      sequenced.set(seq, { start: parsed.start, chunk: chunk });
      continue;
    }
    if (sawSequenced) throw new Error("Mixed numbered and legacy chat export lines");
    sawLegacy = true;
    if (!parsed.start) {
      if (!legacyLineStarted) {
        throw new Error("Chat export is missing earlier chunks (continuation before first RBR| line)");
      }
      legacyOut += parsed.payload;
    } else {
      if (legacyOut.length > 0) legacyOut += "\n";
      legacyOut += parsed.payload;
      legacyLineStarted = true;
    }
  }
  if (sawSequenced) {
    if (!total) throw new Error("Chat export has no trace chunks");
    const missing = [];
    for (let seq = 1; seq <= total; seq++) {
      if (!sequenced.has(seq)) missing.push(seq);
    }
    if (missing.length > 0) {
      throw new Error("Chat export is missing chunk(s): " + formatMissingChunks(missing));
    }
    let out = "";
    let lineStarted = false;
    for (let seq = 1; seq <= total; seq++) {
      const item = sequenced.get(seq);
      if (item.start) {
        if (out.length > 0) out += "\n";
        out += item.chunk;
        lineStarted = true;
      } else {
        if (!lineStarted) {
          throw new Error("Chat export is missing the start of a trace line (chunk " + seq + ")");
        }
        out += item.chunk;
      }
    }
    return out.trim();
  }
  if (!sawLegacy) throw new Error("Chat export has no trace lines");
  return legacyOut.trim();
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
