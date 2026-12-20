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

// Chunk sizes and limits.
assert.deepEqual(Trace.splitChunks("abcdef", 2), ["ab", "cd", "ef"]);
assert.deepEqual(Trace.splitChunks("abc", 10), ["abc"]);
assert.equal(Trace.createTrace({}).header.format, "RBRTRACE1");
assert.equal(Trace.MAX_EVENTS, 6000);
assert.equal(Trace.SAMPLE_INTERVAL_TICKS, 2);
assert.equal(Trace.TICKS_PER_SECOND, 20);

// A trace with one line and a bad magic must fail.
assert.throws(() => Trace.parseTraceText('{"format":"NOPE"}'), /RBRTRACE1/);
assert.throws(() => Trace.parseTraceText(""), /empty/i);

console.log("trace.js tests passed: " + parsed.events.length + " events, " + lines.length + " chat lines");
