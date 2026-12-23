// Test double for @minecraft/server 1.17.0 (stable track, Minecraft 1.21.60+).
//
// Event and API shapes follow the official @minecraft/server@1.17.0 index.d.ts:
//   - EntityRemoveAfterEvent: removedEntityId, typeId (no location)
//   - PlayerLeaveAfterEvent: playerId, playerName
//   - EntityHurtAfterEvent: hurtEntity, damage, damageSource.cause
//   - EntitySpawnAfterEvent: entity, cause
//   - PlayerBreakBlockAfterEvent: player, block, brokenBlockPermutation, dimension
//   - PlayerPlaceBlockAfterEvent: player, block, dimension
//   - ScriptEventCommandMessageAfterEvent: id, message, sourceType
//   - System: currentTick, runInterval(callback, tickInterval), clearRun(runId)
//   - World: getAllPlayers(), getDynamicProperty(), setDynamicProperty(), sendMessage(),
//     getTimeOfDay(), afterEvents.*
//
// This is a Node test double. It is not Minecraft and cannot prove in-game behavior.

const SIGNALS = [
  "playerBreakBlock",
  "playerPlaceBlock",
  "entitySpawn",
  "entityRemove",
  "entityHurt",
  "playerLeave",
  "playerSpawn",
  "weatherChange",
  "scriptEventReceive",
];
const SCRIPT_SIGNALS = new Set(["scriptEventReceive"]);
const MAX_DYNAMIC_STRING = 32767;

const state = {
  players: [],
  entities: [],
  messages: [],
  currentTick: 0,
  timeOfDay: 1000,
  day: 0,
  dynamicProperties: new Map(),
  intervals: new Map(),
  nextRunId: 1,
  clearedRunIds: [],
  signalModes: new Map(),
  dynamicWriteFailure: null,
  failGetAllPlayers: false,
  failGetEntities: false,
  failPlayerMethods: new Set(),
  commands: [],
  fovCommands: [],
  blocks: new Map(),
  nextEntityId: 1000,
  weather: "clear",
  cameraCalls: [],
  playerTeleports: [],
  entityTeleports: [],
  removedEntities: [],
  damagedEntities: [],
  failSpawnEntity: false,
  failSetBlock: false,
};

// Dimension.getEntities(options) with EntityQueryOptions from @minecraft/server 1.17.0:
// location, maxDistance, excludeTypes (EntityFilter). Loaded entities and players only.
function queryEntities(dimensionId, options = {}) {
  const excluded = new Set(options.excludeTypes || []);
  const candidates = state.entities.concat(state.players);
  const result = [];
  for (const entity of candidates) {
    if (!entity || excluded.has(entity.typeId)) continue;
    try {
      if (!entity.dimension || entity.dimension.id !== dimensionId) continue;
      if (options.location && options.maxDistance !== undefined) {
        const dx = entity.location.x - options.location.x;
        const dy = entity.location.y - options.location.y;
        const dz = entity.location.z - options.location.z;
        if (dx * dx + dy * dy + dz * dz > options.maxDistance * options.maxDistance) continue;
      }
      result.push(entity);
    } catch (ignored) {
    }
  }
  return result;
}

function blockKey(dimension, location) {
  return dimension + "|" + Math.floor(location.x) + "|" + Math.floor(location.y) + "|" + Math.floor(location.z);
}

function getBlock(dimension, location) {
  const key = blockKey(dimension, location);
  const typeId = state.blocks.get(key) || "minecraft:air";
  return createBlock(typeId, { x: Math.floor(location.x), y: Math.floor(location.y), z: Math.floor(location.z) }, dimension);
}

function setBlockType(dimension, location, blockType) {
  if (state.failSetBlock) throw new Error("setBlockType is not available in this test");
  const typeId = typeof blockType === "string" ? blockType : String(blockType && blockType.id ? blockType.id : blockType);
  state.blocks.set(blockKey(dimension, location), typeId);
}

function spawnEntityInDimension(dimension, identifier, location) {
  if (state.failSpawnEntity) throw new Error("spawnEntity is not available in this test");
  const entity = createEntity({
    id: "replay-" + state.nextEntityId++,
    typeId: String(identifier),
    location,
    dimension,
  });
  state.entities.push(entity);
  return entity;
}

function runDimensionCommand(dimension, command) {
  state.commands.push({ source: dimension, command: String(command) });
  if (/\/weather\s+(clear|rain|thunder)/i.test(String(command))) {
    state.weather = RegExp.$1.toLowerCase();
  }
  return { successCount: 1 };
}

function createDimension(id) {
  return {
    id,
    getEntities(options) {
      if (state.failGetEntities) throw new Error("getEntities is not available in this test");
      return queryEntities(id, options);
    },
    getBlock(location) {
      return getBlock(id, location);
    },
    setBlockType(location, blockType) {
      setBlockType(id, location, blockType);
    },
    spawnEntity(identifier, location) {
      return spawnEntityInDimension(id, identifier, location);
    },
    runCommand(command) {
      return runDimensionCommand(id, command);
    },
  };
}

function createSignal(name) {
  const handlers = [];
  return {
    _mockName: name,
    _handlers: handlers,
    subscribe(callback) {
      if (typeof callback !== "function") throw new TypeError("Signal callback must be a function");
      handlers.push(callback);
      return (removed) => {
        const index = handlers.indexOf(removed || callback);
        if (index >= 0) handlers.splice(index, 1);
      };
    },
  };
}

const worldAfterEvents = {};
const systemAfterEvents = {};

function rebuildSignals() {
  for (const key of Object.keys(worldAfterEvents)) delete worldAfterEvents[key];
  for (const key of Object.keys(systemAfterEvents)) delete systemAfterEvents[key];
  for (const name of SIGNALS) {
    const target = SCRIPT_SIGNALS.has(name) ? systemAfterEvents : worldAfterEvents;
    const mode = state.signalModes.get(name) || "normal";
    if (mode === "missing") {
      target[name] = undefined;
    } else if (mode === "throws") {
      target[name] = {
        subscribe() {
          throw new Error("Signal " + name + " is not available in this test");
        },
      };
    } else {
      target[name] = createSignal(name);
    }
  }
}

function getAllPlayers() {
  if (state.failGetAllPlayers) throw new Error("getAllPlayers is not available in this test");
  return state.players.slice();
}

function getDynamicProperty(identifier) {
  return state.dynamicProperties.get(identifier);
}

function setDynamicProperty(identifier, value) {
  if (state.dynamicWriteFailure) state.dynamicWriteFailure(identifier, value);
  if (typeof identifier !== "string" || identifier.length === 0) {
    throw new TypeError("Dynamic property identifier must be a non-empty string");
  }
  if (value === undefined) {
    state.dynamicProperties.delete(identifier);
    return;
  }
  if (typeof value === "string" && value.length > MAX_DYNAMIC_STRING) {
    throw new Error("Dynamic property string is longer than " + MAX_DYNAMIC_STRING + " characters");
  }
  if (typeof value !== "string" && typeof value !== "number" && typeof value !== "boolean" &&
      typeof value !== "object") {
    throw new TypeError("Unsupported dynamic property value type: " + typeof value);
  }
  state.dynamicProperties.set(identifier, value);
}

function sendMessage(message) {
  state.messages.push(String(message));
}

function getTimeOfDay() {
  return state.timeOfDay;
}

function getDay() {
  return state.day;
}

function setTimeOfDay(value) {
  state.timeOfDay = Number(value);
}

export const world = {
  afterEvents: worldAfterEvents,
  beforeEvents: {},
  getAllPlayers,
  getDynamicProperty,
  setDynamicProperty,
  sendMessage,
  getTimeOfDay,
  getDay,
  setTimeOfDay: setTimeOfDay,
  getDimension(id) {
    return createDimension(String(id));
  },
};

function runInterval(callback, tickInterval) {
  if (typeof callback !== "function") throw new TypeError("runInterval callback must be a function");
  const period = tickInterval === undefined ? 1 : Math.floor(Number(tickInterval));
  if (!Number.isFinite(period) || period <= 0) {
    throw new RangeError("runInterval tickInterval must be a positive number");
  }
  const id = state.nextRunId++;
  state.intervals.set(id, {
    id,
    callback,
    interval: period,
    nextTick: state.currentTick + period,
  });
  return id;
}

function clearRun(runId) {
  if (state.intervals.delete(runId)) state.clearedRunIds.push(runId);
}

export const system = {
  afterEvents: systemAfterEvents,
  get currentTick() {
    return state.currentTick;
  },
  runInterval,
  clearRun,
};

// ------------------------------------------------------------------ realistic game objects

export function createPlayer(options = {}) {
  const location = options.location || { x: 0, y: 64, z: 0 };
  const rotation = options.rotation || { x: 0, y: 0 };
  const velocity = options.velocity || { x: 0, y: 0, z: 0 };
  return {
    id: options.id || "player-1",
    name: options.name || "Steve",
    typeId: "minecraft:player",
    location: { x: location.x, y: location.y, z: location.z },
    dimension: createDimension(options.dimension || "minecraft:overworld"),
    selectedSlotIndex: options.selectedSlotIndex || 0,
    _rotation: { x: rotation.x, y: rotation.y },
    _velocity: { x: velocity.x, y: velocity.y, z: velocity.z },
    _flags: options.flags || {},
    _cameraCalls: [],
    getRotation() {
      if (state.failPlayerMethods.has("getRotation")) throw new Error("getRotation is not available");
      return { x: this._rotation.x, y: this._rotation.y };
    },
    getVelocity() {
      if (state.failPlayerMethods.has("getVelocity")) throw new Error("getVelocity is not available");
      return { x: this._velocity.x, y: this._velocity.y, z: this._velocity.z };
    },
    teleport(location, teleportOptions) {
      const options = teleportOptions || {};
      this.location.x = location.x;
      this.location.y = location.y;
      this.location.z = location.z;
      if (options.rotation) {
        this._rotation.x = options.rotation.x;
        this._rotation.y = options.rotation.y;
      }
      if (options.dimension && options.dimension.id) this.dimension = options.dimension;
      state.playerTeleports.push({ id: this.id, x: location.x, y: location.y, z: location.z, options: options });
    },
    runCommand(command) {
      state.commands.push({ source: this.id, command: String(command) });
      if (/\/camera\s+@s\s+fov_set/i.test(String(command))) {
        state.fovCommands.push(String(command));
      }
      return { successCount: 1 };
    },
    camera: {
      setCamera(preset, options) {
        state.cameraCalls.push({ preset, options: options || {}, cleared: false, playerId: this.id });
        this.lastCamera = options || null;
      },
      clear() {
        state.cameraCalls.push({ preset: null, options: null, cleared: true, playerId: this.id });
        this.lastCamera = null;
      },
    },
  };
}

export function createEntity(options = {}) {
  const location = options.location || { x: 0, y: 64, z: 0 };
  const rotation = options.rotation || { x: 0, y: 0 };
  return {
    id: options.id || "entity-1",
    typeId: options.typeId || "minecraft:zombie",
    location: { x: location.x, y: location.y, z: location.z },
    _rotation: { x: rotation.x, y: rotation.y },
    dimension: createDimension(options.dimension || "minecraft:overworld"),
    _removed: false,
    isValid() {
      return !this._removed;
    },
    getRotation() {
      return { x: this._rotation.x, y: this._rotation.y };
    },
    teleport(nextLocation, teleportOptions) {
      if (this._removed) throw new Error("Entity is removed");
      const teleport = teleportOptions || {};
      this.location.x = nextLocation.x;
      this.location.y = nextLocation.y;
      this.location.z = nextLocation.z;
      if (teleport.rotation) {
        this._rotation.x = teleport.rotation.x;
        this._rotation.y = teleport.rotation.y;
      }
      state.entityTeleports.push({ id: this.id, x: nextLocation.x, y: nextLocation.y, z: nextLocation.z });
    },
    remove() {
      this._removed = true;
      state.removedEntities.push(this.id);
      state.entities = state.entities.filter((entity) => entity !== this && entity.id !== this.id);
    },
    applyDamage(amount, options) {
      if (this._removed) throw new Error("Entity is removed");
      state.damagedEntities.push({ id: this.id, amount, options: options || null });
    },
  };
}

export function createBlock(typeId, location, dimension = "minecraft:overworld") {
  return {
    typeId,
    type: { id: typeId },
    location: { x: location.x, y: location.y, z: location.z },
    dimension: { id: dimension },
  };
}

export function breakBlockEvent(player, typeId, location) {
  const block = createBlock(typeId, location, player.dimension.id);
  return {
    player,
    block,
    dimension: block.dimension,
    brokenBlockPermutation: { type: { id: typeId } },
  };
}

export function placeBlockEvent(player, typeId, location) {
  const block = createBlock(typeId, location, player.dimension.id);
  return { player, block, dimension: block.dimension };
}

export function entitySpawnEvent(entity, cause = "Spawned") {
  return { entity, cause };
}

// Official 1.17.0 shape: no location field.
export function entityRemoveEvent(entity) {
  return { removedEntityId: String(entity.id), typeId: entity.typeId };
}

export function entityHurtEvent(entity, damage, cause = "entityAttack") {
  return { hurtEntity: entity, damage, damageSource: { cause } };
}

export function playerLeaveEvent(player) {
  return { playerId: player.id, playerName: player.name };
}

export function playerSpawnEvent(player, initialSpawn = true) {
  return { player, initialSpawn };
}

export function weatherChangeEvent(newWeather, previousWeather, dimension = "minecraft:overworld") {
  return { dimension, newWeather, previousWeather };
}

// ------------------------------------------------------------------ mock controls

export const mock = {
  reset(options = {}) {
    if (!options.keepPlayers) state.players = [];
    if (!options.keepEntities) state.entities = [];
    if (!options.keepStorage) state.dynamicProperties.clear();
    state.messages = [];
    state.currentTick = options.currentTick || 0;
    state.timeOfDay = options.timeOfDay === undefined ? 1000 : options.timeOfDay;
    state.day = options.day === undefined ? 0 : options.day;
    state.intervals.clear();
    state.nextRunId = 1;
    state.clearedRunIds = [];
    state.signalModes.clear();
    state.dynamicWriteFailure = null;
    state.failGetAllPlayers = false;
    state.failGetEntities = false;
    state.failPlayerMethods.clear();
    state.commands = [];
    state.fovCommands = [];
    state.blocks = new Map();
    state.weather = options.weather || "clear";
    state.nextEntityId = options.nextEntityId || 1000;
    state.cameraCalls = [];
    state.playerTeleports = [];
    state.entityTeleports = [];
    state.removedEntities = [];
    state.damagedEntities = [];
    state.failSpawnEntity = false;
    state.failSetBlock = false;
    world.getTimeOfDay = getTimeOfDay;
    world.getDay = getDay;
    world.setTimeOfDay = setTimeOfDay;
    rebuildSignals();
  },

  get commands() { return state.commands.slice(); },
  get fovCommands() { return state.fovCommands.slice(); },
  get cameraCalls() { return state.cameraCalls.slice(); },
  get playerTeleports() { return state.playerTeleports.slice(); },
  get entityTeleports() { return state.entityTeleports.slice(); },
  get removedEntities() { return state.removedEntities.slice(); },
  get damagedEntities() { return state.damagedEntities.slice(); },
  get spawnedEntities() { return state.entities.slice(); },
  get weather() { return state.weather; },

  setBlock(dimension, location, typeId) {
    state.blocks.set(blockKey(dimension, location), typeId);
  },

  blockAt(dimension, location) {
    const typeId = state.blocks.get(blockKey(dimension, location));
    if (typeId === undefined) return "minecraft:air";
    return typeId;
  },

  setFailSpawnEntity(value) {
    state.failSpawnEntity = value;
  },

  setFailSetBlock(value) {
    state.failSetBlock = value;
  },

  get messages() {
    return state.messages.slice();
  },

  setPlayers(players) {
    state.players = players.slice();
  },

  addPlayer(player) {
    state.players.push(player);
  },

  removePlayer(nameOrId) {
    state.players = state.players.filter((p) => p.name !== nameOrId && p.id !== nameOrId);
  },

  setEntities(entities) {
    state.entities = entities.slice();
  },

  addEntity(entity) {
    if (!state.entities.some((item) => item.id === entity.id)) state.entities.push(entity);
  },

  removeEntity(id) {
    state.entities = state.entities.filter((entity) => entity.id !== id);
  },

  setGetEntitiesFailure(value) {
    state.failGetEntities = value;
  },

  setTimeOfDay(value) {
    state.timeOfDay = value;
  },

  setTimeOfDayAvailable(available) {
    world.getTimeOfDay = available ? getTimeOfDay : undefined;
  },

  setDay(value) {
    state.day = value;
  },

  setDayAvailable(available) {
    world.getDay = available ? getDay : undefined;
  },

  seedStorage(values) {
    for (const [key, value] of Object.entries(values)) {
      state.dynamicProperties.set(key, value);
    }
  },

  storageKeys() {
    return Array.from(state.dynamicProperties.keys()).sort();
  },

  setSignalMode(name, mode) {
    state.signalModes.set(name, mode);
    rebuildSignals();
  },

  subscriberCount(name) {
    const target = SCRIPT_SIGNALS.has(name) ? systemAfterEvents : worldAfterEvents;
    const signal = target[name];
    if (!signal || !Array.isArray(signal._handlers)) return -1;
    return signal._handlers.length;
  },

  emitAfterEvent(name, event) {
    // Keep the mock world state in step with lifecycle events, like the real game.
    if (name === "entitySpawn" && event && event.entity) {
      const entity = event.entity;
      if (!state.entities.some((item) => item.id === entity.id)) state.entities.push(entity);
    } else if (name === "entityRemove" && event && event.removedEntityId !== undefined) {
      state.entities = state.entities.filter((entity) => entity.id !== event.removedEntityId);
    }
    const target = SCRIPT_SIGNALS.has(name) ? systemAfterEvents : worldAfterEvents;
    const signal = target[name];
    if (!signal || !Array.isArray(signal._handlers)) return false;
    for (const handler of signal._handlers.slice()) handler(event);
    return true;
  },

  emitScriptEvent(id, message = "") {
    return this.emitAfterEvent("scriptEventReceive", {
      id,
      message,
      sourceType: "Server",
    });
  },

  advance(ticks) {
    for (let step = 0; step < ticks; step++) {
      state.currentTick += 1;
      let guard = 0;
      while (true) {
        const due = Array.from(state.intervals.values())
          .filter((entry) => entry.nextTick <= state.currentTick)
          .sort((a, b) => a.nextTick - b.nextTick || a.id - b.id);
        if (due.length === 0) break;
        const entry = due[0];
        entry.nextTick += entry.interval;
        entry.callback();
        if (++guard > 1000) throw new Error("Mock interval loop did not settle");
      }
    }
  },

  activeIntervals() {
    return Array.from(state.intervals.values()).map((entry) => ({
      id: entry.id,
      interval: entry.interval,
      nextTick: entry.nextTick,
    }));
  },

  activeRunIds() {
    return Array.from(state.intervals.keys()).sort((a, b) => a - b);
  },

  clearedRunIds() {
    return state.clearedRunIds.slice();
  },

  failDynamicPropertyWrites(message = "dynamic property write failed") {
    state.dynamicWriteFailure = () => {
      throw new Error(message);
    };
  },

  failPlayerMethod(name) {
    state.failPlayerMethods.add(name);
  },

  clearPlayerMethodFailure(name) {
    if (name === undefined) state.failPlayerMethods.clear();
    else state.failPlayerMethods.delete(name);
  },

  setGetAllPlayersFailure(value) {
    state.failGetAllPlayers = value;
  },
};
