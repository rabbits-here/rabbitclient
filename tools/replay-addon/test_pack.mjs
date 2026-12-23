// Node test for the bundled Rabbit Replay Recorder behavior pack.
// Run: node tools/replay-addon/test_pack.mjs
//
// It checks the manifest, UUIDs, dependencies, script module version and that the copy
// bundled into the Android app assets is byte-identical to the source pack.
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import * as Trace from "./rabbit_replay_bp/scripts/trace.js";

const here = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(here, "..", "..");
const sourceDir = path.join(here, "rabbit_replay_bp");
const assetDir = path.join(repo, "app", "src", "main", "assets", "replay", "rabbit_replay_bp");
const manifestPath = path.join(sourceDir, "manifest.json");
const manifest = JSON.parse(fs.readFileSync(manifestPath, "utf8"));
const assetManifest = JSON.parse(fs.readFileSync(path.join(assetDir, "manifest.json"), "utf8"));

assert.deepEqual(assetManifest, manifest, "bundled manifest must match tools/replay-addon manifest");
assert.equal(manifest.format_version, 2);
assert.equal(manifest.header.min_engine_version.join("."), "1.21.60");
assert.deepEqual(manifest.header.version, [1, 1, 0], "pack version must match trace.js ADDON_VERSION");
assert.equal(Trace.ADDON_VERSION, manifest.header.version.join("."));

assert.equal(manifest.dependencies.length, 1);
assert.equal(manifest.dependencies[0].module_name, "@minecraft/server");
assert.equal(manifest.dependencies[0].version, "1.17.0");
assert.equal(Trace.MODULE_VERSION, manifest.dependencies[0].version);

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const uuids = [manifest.header.uuid, ...manifest.modules.map((module) => module.uuid)];
for (const uuid of uuids) {
  assert.match(uuid, UUID_RE, "UUID must be a valid v4 UUID: " + uuid);
}
assert.equal(new Set(uuids).size, uuids.length, "header and module UUIDs must be unique");

const types = manifest.modules.map((module) => module.type);
assert.ok(types.includes("data"), "behavior pack needs a data module");
assert.ok(types.includes("script"), "behavior pack needs a script module");
assert.deepEqual(types.sort(), ["data", "script"], "unexpected module list");
const scriptModule = manifest.modules.find((module) => module.type === "script");
assert.equal(scriptModule.language, "javascript");
assert.equal(scriptModule.entry, "scripts/main.js");

const expectedFiles = [
  "manifest.json",
  "scripts/main.js",
  "scripts/trace.js",
  "scripts/playback.js",
  "scripts/playback_data.js",
];
for (const relative of expectedFiles) {
  const source = path.join(sourceDir, relative);
  const asset = path.join(assetDir, relative);
  assert.ok(fs.existsSync(source), "missing pack file: " + relative);
  assert.ok(fs.existsSync(asset), "missing bundled asset: " + relative);
  assert.deepEqual(
    fs.readFileSync(asset),
    fs.readFileSync(source),
    "bundled asset differs from source pack: " + relative,
  );
}
assert.ok(manifest.modules.some((module) => module.entry === "scripts/main.js"));
assert.ok(fs.existsSync(path.join(sourceDir, scriptModule.entry)));
assert.ok(fs.existsSync(path.join(sourceDir, "scripts", "trace.js")), "main.js imports ./trace.js");
assert.ok(fs.existsSync(path.join(sourceDir, "scripts", "playback.js")), "main.js imports ./playback.js");
assert.ok(fs.existsSync(path.join(sourceDir, "scripts", "playback_data.js")), "main.js imports ./playback_data.js");

function listFiles(dir, prefix = "") {
  const result = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const relative = prefix ? prefix + "/" + entry.name : entry.name;
    if (entry.isDirectory()) result.push(...listFiles(path.join(dir, entry.name), relative));
    else result.push(relative);
  }
  return result.sort();
}
assert.deepEqual(listFiles(sourceDir), expectedFiles.slice().sort(), "unexpected files in the source pack");
assert.deepEqual(listFiles(assetDir), expectedFiles.slice().sort(), "unexpected files in the bundled pack");

console.log("behavior pack manifest and bundled assets passed: " + expectedFiles.length + " files");
