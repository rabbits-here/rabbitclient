// Node test for the pure trace logic of the Rabbit Replay behavior pack.
// Run: node tools/replay-addon/test_trace.mjs
import assert from "node:assert/strict";
import * as Trace from "./rabbit_replay_bp/scripts/trace.js";

const trace = Trace.createTrace({
  player: "Steve",
  dimension: "minecraft:overworld",
  recordedAtMs: 1766188800000,
});
assert.equal(Trace.addEvent(trace, { t: 0, k: "player", x: 1.5, y: 64, z: -2.5, yaw: 90, pitch: -10, dim: "minecraft:overworld" }), true);
assert.equal(Trace.addEvent(trace, { t: 4, k: "break", block: "minecraft:stone", x: 2, y: 63, z: -2, dim: "minecraft:overworld", player: "Steve" }), true);
assert.equal(Trace.addEvent(trace, { t: 6, k: "entity_spawn", id: "42", type: "minecraft:zombie", x: 4.5, y: 64, z: -2.5, dim: "minecraft:overworld" }), true);
Trace.addNote(trace, "recording_stopped", 8);

const text = Trace.serializeTrace(trace);
const parsed = Trace.parseTraceText(text);
assert.equal(parsed.header.format, Trace.MAGIC);
assert.equal(parsed.header.player, "Steve");
assert.equal(parsed.events.length, 4);
assert.equal(parsed.events[1].k, "break");

// Chat export round trip: split into RBR| / RBR+| chunks, add noise, rebuild.
const lines = Trace.chatLines(text);
assert.ok(lines.length > 1, "A trace should split into more than one chat line");
assert.equal(lines[lines.length - 1], "RBR|END");
for (const line of lines) assert.ok(line.indexOf("\n") < 0, "A chat line must not contain a newline");
assert.ok(lines.some((line) => line.startsWith("RBR+|")), "Long trace lines use RBR+|");
const noisy = lines.map((line, index) => "chat " + index + " " + line);
const joined = Trace.joinExportLines(noisy);
assert.equal(joined, text);
assert.deepEqual(Trace.parseTraceText(joined), parsed);

// A single very long line must split across RBR+| continuation lines.
const longLine = JSON.stringify({ t: 0, k: "note", note: "x".repeat(450) });
const longChat = Trace.chatLines(longLine);
assert.ok(longChat.filter((line) => line.startsWith("RBR+|")).length >= 2);
assert.equal(Trace.joinExportLines(longChat), longLine);

// Every source line starts with RBR|; only extra chunks of the same line use RBR+|.
const multi = "a".repeat(Trace.CHAT_CHUNK_SIZE) + "\n" + "b".repeat(Trace.CHAT_CHUNK_SIZE + 1);
const multiLines = Trace.chatLines(multi);
assert.deepEqual(multiLines, [
  "RBR|1/3|" + "a".repeat(Trace.CHAT_CHUNK_SIZE),
  "RBR|2/3|" + "b".repeat(Trace.CHAT_CHUNK_SIZE),
  "RBR+|3/3|b",
  "RBR|END",
]);
assert.equal(Trace.joinExportLines(multiLines), multi);
assert.equal(multiLines.filter((line) => line.startsWith("RBR+|")).length, 1);
assert.equal(multiLines.filter((line) => line.startsWith("RBR|") && line !== "RBR|END").length, 2);
const multiChunks = multiLines.slice(0, -1);
assert.equal(multiChunks.length, 3, "two RBR| lines and one RBR+| line, without RBR|END");

// Chunk sizes and limits.
assert.deepEqual(Trace.splitChunks("abcdef", 2), ["ab", "cd", "ef"]);
assert.deepEqual(Trace.splitChunks("abc", 10), ["abc"]);
assert.equal(Trace.createTrace({}).header.format, "RBRTRACE1");
assert.equal(Trace.MAX_EVENTS, 6000);
assert.equal(Trace.SAMPLE_INTERVAL_TICKS, 2);
assert.equal(Trace.TICKS_PER_SECOND, 20);

// Multi-line traces keep line breaks when chunks are joined.
const wrapped = Trace.chatLines(text);
assert.equal(wrapped[wrapped.length - 1], "RBR|END");
assert.equal(wrapped.filter((line) => line.startsWith("RBR+|")).length > 0, true);
assert.equal(Trace.joinExportLines(wrapped), text);

// Numbered chunks: out-of-order pages, exact duplicates, missing chunks, conflicts and bad data.
const numbered = Trace.chatLines(text);
const dataOnly = numbered.slice(0, -1);
assert.equal(Trace.joinExportLines(dataOnly.slice().reverse()), text, "out-of-order pages must sort");
assert.equal(Trace.joinExportLines(dataOnly.concat(dataOnly)), text, "exact duplicate pages must be ignored");
assert.throws(
  () => Trace.joinExportLines(dataOnly.filter((_, index) => index !== 1)),
  /missing chunk\(s\): 2/,
  "a missing chunk must be reported",
);
assert.throws(
  () => Trace.joinExportLines(dataOnly.filter((_, index) => index !== 1 && index !== 2)),
  /missing chunk\(s\): 2-3/,
  "a missing chunk range must be reported",
);
assert.throws(
  () => Trace.joinExportLines(dataOnly.map((line, index) => {
    if (index !== 1) return line;
    const parts = line.split("|");
    parts[parts.length - 1] += "X";
    return parts.join("|");
  }).concat([dataOnly[1]])),
  /Duplicate chat chunk 2 has different data/,
);
const conflictChunk = dataOnly[1] + "X";
assert.throws(
  () => Trace.joinExportLines([...dataOnly, conflictChunk]),
  /Duplicate chat chunk 2 has different data/,
);
const otherTotal = dataOnly[0].replace(
  /^RBR\|1\/\d+\|/,
  "RBR|1/" + (dataOnly.length + 1) + "|",
);
assert.throws(
  () => Trace.joinExportLines([otherTotal, ...dataOnly.slice(1)]),
  /different exports/,
);

// Corrupted JSON inside a complete set of chunks is rejected by parseTraceText.
const corrupt = dataOnly.slice();
corrupt[0] = corrupt[0].replace(/\|\{.*$/, "|{\"format\":");
assert.throws(() => Trace.parseTraceText(Trace.joinExportLines(corrupt)));

// Legacy unnumbered exports still join; an orphan continuation is rejected.
const legacyMulti = [
  "RBR|" + "a".repeat(Trace.CHAT_CHUNK_SIZE),
  "RBR|" + "b".repeat(Trace.CHAT_CHUNK_SIZE),
  "RBR+|b",
  "RBR|END",
];
assert.equal(Trace.joinExportLines(legacyMulti), multi);
assert.throws(() => Trace.joinExportLines(["RBR+|orphan", "RBR|END"]), /missing earlier chunks/);
assert.throws(() => Trace.joinExportLines(["chat noise only"]), /no trace lines/);
assert.throws(() => Trace.joinExportLines("RBR|END".split("\n")), /no trace lines/);

// A trace with one line and a bad magic must fail.
assert.throws(() => Trace.parseTraceText('{"format":"NOPE"}'), /RBRTRACE1/);
assert.throws(() => Trace.parseTraceText(""), /empty/i);

const chunks = lines.filter((line) => line !== "RBR|END");
console.log("trace.js tests passed: " + parsed.events.length + " events, " + chunks.length + " chat chunks");
