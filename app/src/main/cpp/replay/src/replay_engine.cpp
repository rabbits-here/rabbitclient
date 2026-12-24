#include "replay_engine.hpp"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <cstdio>
#include <limits>
#include <sys/stat.h>
#include <unordered_map>

namespace rabbit::engine {
namespace {

uint64_t readBe64(const uint8_t* p) {
    uint64_t value = 0;
    for (int i = 0; i < 8; ++i) value = (value << 8) | p[i];
    return value;
}

uint32_t readBe32(const uint8_t* p) {
    return (static_cast<uint32_t>(p[0]) << 24) | (static_cast<uint32_t>(p[1]) << 16) |
        (static_cast<uint32_t>(p[2]) << 8) | static_cast<uint32_t>(p[3]);
}

uint32_t crcTableEntry(uint32_t index) {
    uint32_t c = index;
    for (int k = 0; k < 8; ++k) c = (c & 1) ? (0xEDB88320u ^ (c >> 1)) : (c >> 1);
    return c;
}

uint32_t crcOf(const uint8_t* data, size_t size) {
    static uint32_t table[256];
    static bool ready = false;
    if (!ready) {
        for (uint32_t i = 0; i < 256; ++i) table[i] = crcTableEntry(i);
        ready = true;
    }
    uint32_t crc = 0xFFFFFFFFu;
    for (size_t i = 0; i < size; ++i) crc = table[(crc ^ data[i]) & 0xff] ^ (crc >> 8);
    return crc ^ 0xFFFFFFFFu;
}

bool flatKeyPosition(const std::string& json, const char* key, size_t& valuePosition) {
    const std::string token = std::string("\"") + key + "\"";
    size_t search = 0;
    while (true) {
        const size_t found = json.find(token, search);
        if (found == std::string::npos) return false;
        size_t pos = found + token.size();
        while (pos < json.size() && (json[pos] == ' ' || json[pos] == '\t' || json[pos] == '\n' ||
                                     json[pos] == '\r')) ++pos;
        if (pos >= json.size() || json[pos] != ':') {
            search = found + token.size();
            continue;
        }
        ++pos;
        while (pos < json.size() && (json[pos] == ' ' || json[pos] == '\t' || json[pos] == '\n' ||
                                     json[pos] == '\r')) ++pos;
        valuePosition = pos;
        return true;
    }
}

bool flatNumber(const std::string& json, const char* key, double& out) {
    size_t pos = 0;
    if (!flatKeyPosition(json, key, pos)) return false;
    char* end = nullptr;
    const double value = std::strtod(json.c_str() + pos, &end);
    if (end == json.c_str() + pos || !std::isfinite(value)) return false;
    out = value;
    return true;
}

bool flatString(const std::string& json, const char* key, std::string& out) {
    size_t pos = 0;
    if (!flatKeyPosition(json, key, pos)) return false;
    if (pos >= json.size() || json[pos] != '"') return false;
    ++pos;
    std::string value;
    while (pos < json.size()) {
        const char c = json[pos++];
        if (c == '"') {
            out = std::move(value);
            return true;
        }
        if (c != '\\') {
            value.push_back(c);
            continue;
        }
        if (pos >= json.size()) return false;
        const char escape = json[pos++];
        switch (escape) {
            case '"': value.push_back('"'); break;
            case '\\': value.push_back('\\'); break;
            case '/': value.push_back('/'); break;
            case 'b': value.push_back('\b'); break;
            case 'f': value.push_back('\f'); break;
            case 'n': value.push_back('\n'); break;
            case 'r': value.push_back('\r'); break;
            case 't': value.push_back('\t'); break;
            case 'u': {
                if (pos + 4 > json.size()) return false;
                unsigned code = 0;
                for (int i = 0; i < 4; ++i) {
                    const char h = json[pos++];
                    code <<= 4;
                    if (h >= '0' && h <= '9') code |= static_cast<unsigned>(h - '0');
                    else if (h >= 'a' && h <= 'f') code |= static_cast<unsigned>(h - 'a' + 10);
                    else if (h >= 'A' && h <= 'F') code |= static_cast<unsigned>(h - 'A' + 10);
                    else return false;
                }
                if (code < 0x80) {
                    value.push_back(static_cast<char>(code));
                } else if (code < 0x800) {
                    value.push_back(static_cast<char>(0xC0 | (code >> 6)));
                    value.push_back(static_cast<char>(0x80 | (code & 0x3F)));
                } else {
                    value.push_back(static_cast<char>(0xE0 | (code >> 12)));
                    value.push_back(static_cast<char>(0x80 | ((code >> 6) & 0x3F)));
                    value.push_back(static_cast<char>(0x80 | (code & 0x3F)));
                }
                break;
            }
            default: return false;
        }
    }
    return false;
}

bool finiteFloat(double value, float& out) {
    if (!std::isfinite(value) || std::fabs(value) > 1e30) return false;
    out = static_cast<float>(value);
    return std::isfinite(out);
}

bool intValue(double value, int32_t& out) {
    if (!std::isfinite(value) || value < static_cast<double>(std::numeric_limits<int32_t>::min()) ||
        value > static_cast<double>(std::numeric_limits<int32_t>::max())) return false;
    out = static_cast<int32_t>(value);
    return true;
}

bool readPose(const std::string& payload, float& x, float& y, float& z, bool required) {
    double value = 0;
    if (!flatNumber(payload, "x", value)) return !required;
    if (!finiteFloat(value, x)) return false;
    if (!flatNumber(payload, "y", value)) return !required;
    if (!finiteFloat(value, y)) return false;
    if (!flatNumber(payload, "z", value)) return !required;
    if (!finiteFloat(value, z)) return false;
    return true;
}

void readOptionalRotation(const std::string& payload, float& yaw, float& pitch) {
    double value = 0;
    if (flatNumber(payload, "yaw", value)) finiteFloat(value, yaw);
    if (flatNumber(payload, "pitch", value)) finiteFloat(value, pitch);
}

bool eventTypeValid(int code) {
    return code >= static_cast<int>(EventType::WorldBootstrap) &&
        code <= static_cast<int>(EventType::RecorderNote);
}

float lerpAngleDegrees(float from, float to, double fraction) {
    double delta = std::fmod(static_cast<double>(to) - static_cast<double>(from) + 540.0, 360.0) - 180.0;
    return static_cast<float>(from + delta * fraction);
}

bool lexists(const std::string& path, size_t& size) {
    struct stat st {};
    if (::stat(path.c_str(), &st) != 0 || !S_ISREG(st.st_mode)) return false;
    if (st.st_size < 0) return false;
    size = static_cast<size_t>(st.st_size);
    return true;
}

} // namespace

ParseResult parseRecordingBytes(const uint8_t* data, size_t size) {
    ParseResult result;
    auto fail = [&](const std::string& error) -> ParseResult {
        result.ok = false;
        result.error = error;
        result.recording = Recording{};
        return result;
    };
    if (!data) return fail("Replay data is missing");
    if (size < 44) return fail("Replay file is too small");
    if (size > kMaxReplayFileBytes) return fail("Replay file is larger than the supported limit");
    if (std::memcmp(data, "RBR1", 4) != 0 || readBe32(data + 4) != 1) {
        return fail("Not a Rabbit RBR1 replay");
    }
    const uint32_t headerLength = readBe32(data + 8);
    if (headerLength == 0 || headerLength > kMaxHeaderBytes ||
        12ULL + headerLength + 32ULL > size) {
        return fail("Replay header is invalid");
    }
    const uint64_t indexOffset = readBe64(data + size - 32);
    const uint32_t eventCount = readBe32(data + size - 24);
    const int64_t durationUs = static_cast<int64_t>(readBe64(data + size - 20));
    const uint32_t expectedChecksum = readBe32(data + size - 12);
    const uint32_t trailerMagic = readBe32(data + size - 8);
    if (trailerMagic != 0x52425245u) return fail("Replay file is incomplete or damaged (no trailer)");
    if (eventCount > kMaxReplayEvents) return fail("Replay event count is invalid");
    if (durationUs < 0) return fail("Replay duration is invalid");

    const uint64_t eventsStart = 12ULL + headerLength;
    const uint64_t trailerStart = size - 32ULL;
    if (indexOffset < eventsStart || indexOffset > trailerStart) {
        return fail("Replay index offset is invalid");
    }
    const uint32_t actualChecksum = crcOf(data, size - 32);
    if (actualChecksum != expectedChecksum) return fail("Replay checksum does not match");

    // Validate the checkpoint index structure. Checkpoints are informational for playback.
    size_t indexPos = static_cast<size_t>(indexOffset);
    if (trailerStart - indexPos < 4) return fail("Replay index is truncated");
    const uint32_t checkpointCount = readBe32(data + indexPos);
    indexPos += 4;
    if (checkpointCount > kMaxCheckpoints) return fail("Replay checkpoint count is invalid");
    int64_t previousCheckpointTime = -1;
    int64_t previousCheckpointIndex = -1;
    for (uint32_t i = 0; i < checkpointCount; ++i) {
        if (trailerStart - indexPos < 20) return fail("Replay checkpoint index is truncated");
        const int64_t eventIndex = static_cast<int32_t>(readBe32(data + indexPos));
        const int64_t timestampUs = static_cast<int64_t>(readBe64(data + indexPos + 4));
        const uint32_t snapshotLength = readBe32(data + indexPos + 12);
        indexPos += 16;
        if (eventIndex < 0 || eventIndex > eventCount || eventIndex < previousCheckpointIndex) {
            return fail("Replay checkpoint index is invalid");
        }
        if (timestampUs < 0 || timestampUs < previousCheckpointTime) {
            return fail("Replay checkpoint time is invalid");
        }
        if (snapshotLength > kMaxSnapshotBytes || trailerStart - indexPos < snapshotLength + 8ULL) {
            return fail("Replay checkpoint snapshot is truncated");
        }
        indexPos += snapshotLength + 8;
        previousCheckpointIndex = eventIndex;
        previousCheckpointTime = timestampUs;
    }
    if (indexPos != trailerStart) return fail("Replay index size does not match the trailer");

    Recording recording;
    recording.headerJson.assign(reinterpret_cast<const char*>(data + 12), headerLength);
    recording.durationUs = durationUs;
    recording.events.reserve(std::min<size_t>(eventCount, 65536));

    size_t pos = static_cast<size_t>(eventsStart);
    int64_t previousTime = -1;
    int64_t lastEventTime = 0;
    for (uint32_t parsed = 0; parsed < eventCount; ++parsed) {
        if (indexOffset - pos < 16) return fail("Replay event record is damaged");
        const int64_t ts = static_cast<int64_t>(readBe64(data + pos));
        const int typeCode = static_cast<int>(readBe32(data + pos + 8));
        const uint32_t length = readBe32(data + pos + 12);
        pos += 16;
        if (ts < 0 || ts < previousTime) return fail("Replay event timestamp order is invalid");
        if (!eventTypeValid(typeCode)) return fail("Replay event has an unknown type code");
        if (length > kMaxEventPayloadBytes || pos + length > indexOffset) {
            return fail("Replay event record is damaged");
        }
        RawEvent event;
        event.timestampUs = ts;
        event.type = static_cast<EventType>(typeCode);
        event.payload.assign(reinterpret_cast<const char*>(data + pos), length);
        pos += length;
        previousTime = ts;
        lastEventTime = std::max(lastEventTime, ts);
        recording.events.push_back(std::move(event));
    }
    if (pos != indexOffset) return fail("Replay event count does not match the trailer");

    recording.durationUs = std::max<int64_t>({durationUs, lastEventTime, 0});

    for (const RawEvent& event : recording.events) {
        switch (event.type) {
            case EventType::PlayerState: {
                PlayerSample sample;
                sample.timeUs = event.timestampUs;
                if (!readPose(event.payload, sample.x, sample.y, sample.z, true)) {
                    recording.malformedEvents++;
                    break;
                }
                readOptionalRotation(event.payload, sample.yaw, sample.pitch);
                double value = 0;
                if (flatNumber(event.payload, "dimension", value)) {
                    int32_t dimension = 0;
                    if (intValue(value, dimension)) sample.dimension = dimension;
                }
                recording.timeline.push_back({event.timestampUs,
                    static_cast<uint64_t>(recording.timeline.size()), ActionKind::Player,
                    recording.players.size()});
                recording.players.push_back(sample);
                break;
            }
            case EventType::WorldState: {
                WorldSample sample;
                sample.timeUs = event.timestampUs;
                double value = 0;
                if (flatNumber(event.payload, "timeOfDay", value)) {
                    sample.timeOfDay = static_cast<int>(std::lround(value));
                }
                if (flatNumber(event.payload, "rainLevel", value)) finiteFloat(value, sample.rainLevel);
                if (flatNumber(event.payload, "lightningLevel", value)) {
                    finiteFloat(value, sample.lightningLevel);
                }
                if (flatNumber(event.payload, "dimension", value)) {
                    int32_t dimension = 0;
                    if (intValue(value, dimension)) sample.dimension = dimension;
                }
                recording.timeline.push_back({event.timestampUs,
                    static_cast<uint64_t>(recording.timeline.size()), ActionKind::World,
                    recording.worlds.size()});
                recording.worlds.push_back(sample);
                break;
            }
            case EventType::EntitySpawn: {
                EntitySpawnEvent spawn;
                spawn.timeUs = event.timestampUs;
                if (!flatString(event.payload, "id", spawn.id) || spawn.id.empty() ||
                    !flatString(event.payload, "type", spawn.type) || spawn.type.empty()) {
                    recording.malformedEvents++;
                    break;
                }
                spawn.hasPose = readPose(event.payload, spawn.x, spawn.y, spawn.z, false);
                if (!spawn.hasPose) {
                    spawn.x = spawn.y = spawn.z = 0;
                } else {
                    readOptionalRotation(event.payload, spawn.yaw, spawn.pitch);
                }
                recording.timeline.push_back({event.timestampUs,
                    static_cast<uint64_t>(recording.timeline.size()), ActionKind::EntitySpawn,
                    recording.spawns.size()});
                recording.spawns.push_back(spawn);
                break;
            }
            case EventType::EntityDespawn: {
                EntityDespawnEvent despawn;
                despawn.timeUs = event.timestampUs;
                if (!flatString(event.payload, "id", despawn.id) || despawn.id.empty()) {
                    recording.malformedEvents++;
                    break;
                }
                recording.timeline.push_back({event.timestampUs,
                    static_cast<uint64_t>(recording.timeline.size()), ActionKind::EntityDespawn,
                    recording.despawns.size()});
                recording.despawns.push_back(despawn);
                break;
            }
            case EventType::EntityState: {
                EntityStateEvent state;
                state.timeUs = event.timestampUs;
                if (!flatString(event.payload, "id", state.id) || state.id.empty()) {
                    recording.malformedEvents++;
                    break;
                }
                state.hasPose = readPose(event.payload, state.x, state.y, state.z, false);
                if (!state.hasPose) state.x = state.y = state.z = 0;
                readOptionalRotation(event.payload, state.yaw, state.pitch);
                double value = 0;
                if (flatNumber(event.payload, "categories", value)) {
                    state.categories = static_cast<int>(std::lround(value));
                }
                if (flatNumber(event.payload, "hurtTime", value)) {
                    state.hurtTime = static_cast<int>(std::lround(value));
                }
                recording.timeline.push_back({event.timestampUs,
                    static_cast<uint64_t>(recording.timeline.size()), ActionKind::EntityState,
                    recording.entityStates.size()});
                recording.entityStates.push_back(state);
                break;
            }
            case EventType::BlockChange: {
                BlockChangeEvent block;
                block.timeUs = event.timestampUs;
                std::string action;
                if (!flatString(event.payload, "action", action) ||
                    (action != "break" && action != "place")) {
                    recording.malformedEvents++;
                    break;
                }
                block.action = action == "break" ? BlockChangeEvent::Action::Break
                                                 : BlockChangeEvent::Action::Place;
                double value = 0;
                int32_t x = 0, y = 0, z = 0;
                if (!flatNumber(event.payload, "x", value) || !intValue(value, x) ||
                    !flatNumber(event.payload, "y", value) || !intValue(value, y) ||
                    !flatNumber(event.payload, "z", value) || !intValue(value, z)) {
                    recording.malformedEvents++;
                    break;
                }
                block.x = x;
                block.y = y;
                block.z = z;
                if (!flatString(event.payload, "block", block.block) || block.block.empty()) {
                    block.block = "minecraft:unknown";
                }
                recording.timeline.push_back({event.timestampUs,
                    static_cast<uint64_t>(recording.timeline.size()), ActionKind::BlockChange,
                    recording.blocks.size()});
                recording.blocks.push_back(block);
                break;
            }
            case EventType::CameraPose:
            case EventType::WorldBootstrap:
            case EventType::GameEvent:
            case EventType::RecorderNote:
                break;
        }
    }

    // Build per-entity tracks in file order. Each track keeps exact timestamps for interpolation.
    std::unordered_map<std::string, size_t> trackById;
    auto findOrAddTrack = [&](const std::string& id) -> EntityTrack& {
        auto it = trackById.find(id);
        if (it != trackById.end()) return recording.entityTracks[it->second];
        trackById[id] = recording.entityTracks.size();
        recording.entityTracks.push_back(EntityTrack{});
        recording.entityTracks.back().id = id;
        return recording.entityTracks.back();
    };
    for (const TimelineAction& action : recording.timeline) {
        if (action.kind == ActionKind::EntitySpawn) {
            const EntitySpawnEvent& spawn = recording.spawns[action.index];
            EntityTrack& track = findOrAddTrack(spawn.id);
            if (!track.hasSpawn) {
                track.hasSpawn = true;
                track.spawnTimeUs = spawn.timeUs;
                track.type = spawn.type;
            }
            if (spawn.hasPose) {
                track.keys.push_back({spawn.timeUs, true, spawn.x, spawn.y, spawn.z,
                    spawn.yaw, spawn.pitch, 0, 0});
            }
        } else if (action.kind == ActionKind::EntityState) {
            const EntityStateEvent& state = recording.entityStates[action.index];
            EntityTrack& track = findOrAddTrack(state.id);
            track.keys.push_back({state.timeUs, state.hasPose, state.x, state.y, state.z,
                state.yaw, state.pitch, state.categories, state.hurtTime});
        } else if (action.kind == ActionKind::EntityDespawn) {
            const EntityDespawnEvent& despawn = recording.despawns[action.index];
            EntityTrack& track = findOrAddTrack(despawn.id);
            track.despawnTimes.push_back(despawn.timeUs);
        }
    }

    result.ok = true;
    result.error.clear();
    result.recording = std::move(recording);
    return result;
}

ParseResult parseRecordingFile(const std::string& path) {
    ParseResult result;
    size_t size = 0;
    if (!lexists(path, size)) {
        result.error = "Replay file does not exist";
        return result;
    }
    if (size < 44 || size > kMaxReplayFileBytes) {
        result.error = "Replay file size is invalid";
        return result;
    }
    FILE* file = ::fopen(path.c_str(), "rb");
    if (!file) {
        result.error = "Could not open replay file";
        return result;
    }
    std::vector<uint8_t> bytes(size);
    const bool readOk = std::fread(bytes.data(), 1, bytes.size(), file) == bytes.size();
    std::fclose(file);
    if (!readOk) {
        result.error = "Could not read replay file";
        return result;
    }
    return parseRecordingBytes(bytes.data(), bytes.size());
}

bool findPlayerSample(const Recording& recording, int64_t timeUs, PlayerSample& out) {
    if (recording.players.empty()) return false;
    if (timeUs <= recording.players.front().timeUs) {
        out = recording.players.front();
        out.timeUs = timeUs;
        return true;
    }
    if (timeUs >= recording.players.back().timeUs) {
        out = recording.players.back();
        out.timeUs = timeUs;
        return true;
    }
    auto it = std::upper_bound(recording.players.begin(), recording.players.end(), timeUs,
        [](int64_t t, const PlayerSample& sample) { return t < sample.timeUs; });
    if (it == recording.players.begin() || it == recording.players.end()) {
        out = recording.players.back();
        out.timeUs = timeUs;
        return true;
    }
    const PlayerSample& b = *it;
    const PlayerSample& a = *(it - 1);
    const double span = static_cast<double>(b.timeUs - a.timeUs);
    const double f = span <= 0 ? 0.0 : static_cast<double>(timeUs - a.timeUs) / span;
    out = a;
    out.timeUs = timeUs;
    out.x = static_cast<float>(a.x + (b.x - a.x) * f);
    out.y = static_cast<float>(a.y + (b.y - a.y) * f);
    out.z = static_cast<float>(a.z + (b.z - a.z) * f);
    out.yaw = lerpAngleDegrees(a.yaw, b.yaw, f);
    out.pitch = static_cast<float>(a.pitch + (b.pitch - a.pitch) * f);
    out.dimension = b.dimension;
    return true;
}

bool findWorldSample(const Recording& recording, int64_t timeUs, WorldSample& out) {
    if (recording.worlds.empty()) return false;
    if (timeUs <= recording.worlds.front().timeUs) {
        out = recording.worlds.front();
        out.timeUs = timeUs;
        return true;
    }
    if (timeUs >= recording.worlds.back().timeUs) {
        out = recording.worlds.back();
        out.timeUs = timeUs;
        return true;
    }
    auto it = std::upper_bound(recording.worlds.begin(), recording.worlds.end(), timeUs,
        [](int64_t t, const WorldSample& sample) { return t < sample.timeUs; });
    if (it == recording.worlds.begin() || it == recording.worlds.end()) {
        out = recording.worlds.back();
        out.timeUs = timeUs;
        return true;
    }
    const WorldSample& b = *it;
    const WorldSample& a = *(it - 1);
    const double span = static_cast<double>(b.timeUs - a.timeUs);
    const double f = span <= 0 ? 0.0 : static_cast<double>(timeUs - a.timeUs) / span;
    out = a;
    out.timeUs = timeUs;
    out.rainLevel = static_cast<float>(a.rainLevel + (b.rainLevel - a.rainLevel) * f);
    out.lightningLevel = static_cast<float>(a.lightningLevel + (b.lightningLevel - a.lightningLevel) * f);
    const int da = ((a.timeOfDay % 24000) + 24000) % 24000;
    const int db = ((b.timeOfDay % 24000) + 24000) % 24000;
    int delta = (db - da + 24000) % 24000;
    if (delta > 12000) delta -= 24000;
    out.timeOfDay = ((da + static_cast<int>(std::lround(delta * f))) % 24000 + 24000) % 24000;
    out.dimension = b.dimension;
    return true;
}

void sampleReconstruction(const Recording& recording, int64_t timeUs, ReconstructionFrame& out) {
    out = ReconstructionFrame{};
    out.hasPlayer = findPlayerSample(recording, timeUs, out.player);
    out.hasWorld = findWorldSample(recording, timeUs, out.world);

    for (const BlockChangeEvent& event : recording.blocks) {
        if (event.timeUs > timeUs) break;
        out.blockOrder.push_back(&event);
        BlockKey key{event.x, event.y, event.z};
        out.blocks[key].position = key;
        out.blocks[key].action = event.action;
        out.blocks[key].timeUs = event.timeUs;
        out.blocks[key].block = event.action == BlockChangeEvent::Action::Break
            ? std::string("minecraft:air") : event.block;
    }

    for (const EntityTrack& track : recording.entityTracks) {
        if (!track.hasSpawn || timeUs < track.spawnTimeUs) continue;
        bool despawned = false;
        for (int64_t despawnTime : track.despawnTimes) {
            if (despawnTime <= timeUs) {
                despawned = true;
                break;
            }
            if (despawnTime > timeUs) break;
        }
        if (despawned || track.keys.empty()) continue;

        const EntityKeyframe* chosen = nullptr;
        EntityKeyframe interpolated;
        if (timeUs <= track.keys.front().timeUs) {
            chosen = &track.keys.front();
        } else if (timeUs >= track.keys.back().timeUs) {
            chosen = &track.keys.back();
        } else {
            auto it = std::upper_bound(track.keys.begin(), track.keys.end(), timeUs,
                [](int64_t t, const EntityKeyframe& key) { return t < key.timeUs; });
            if (it == track.keys.begin() || it == track.keys.end()) {
                chosen = &track.keys.back();
            } else {
                const EntityKeyframe& b = *it;
                const EntityKeyframe& a = *(it - 1);
                const double span = static_cast<double>(b.timeUs - a.timeUs);
                const double f = span <= 0 ? 0.0 : static_cast<double>(timeUs - a.timeUs) / span;
                interpolated = a;
                interpolated.timeUs = timeUs;
                if (a.hasPose && b.hasPose) {
                    interpolated.x = static_cast<float>(a.x + (b.x - a.x) * f);
                    interpolated.y = static_cast<float>(a.y + (b.y - a.y) * f);
                    interpolated.z = static_cast<float>(a.z + (b.z - a.z) * f);
                    interpolated.yaw = lerpAngleDegrees(a.yaw, b.yaw, f);
                    interpolated.pitch = static_cast<float>(a.pitch + (b.pitch - a.pitch) * f);
                    interpolated.hasPose = true;
                } else if (b.hasPose) {
                    interpolated = b;
                    interpolated.timeUs = timeUs;
                }
                chosen = &interpolated;
            }
        }
        if (!chosen || !chosen->hasPose) continue;
        EntitySnapshot snapshot;
        snapshot.id = track.id;
        snapshot.type = track.type;
        snapshot.x = chosen->x;
        snapshot.y = chosen->y;
        snapshot.z = chosen->z;
        snapshot.yaw = chosen->yaw;
        snapshot.pitch = chosen->pitch;
        snapshot.categories = chosen->categories;
        snapshot.hurtTime = chosen->hurtTime;
        out.entities[track.id] = std::move(snapshot);
    }
}

bool PlaybackClock::load(const Recording& recording) {
    if (state_ == LifecycleState::Playing) return false;
    if (recording.durationUs < 0) return false;
    state_ = LifecycleState::Loaded;
    positionUs_ = 0;
    durationUs_ = recording.durationUs;
    anchorUs_ = 0;
    speed_ = 1.0f;
    ended_ = false;
    return true;
}

bool PlaybackClock::play(int64_t nowUs) {
    if (state_ == LifecycleState::Playing) return true;
    if (state_ != LifecycleState::Loaded && state_ != LifecycleState::Paused) return false;
    if (positionUs_ >= durationUs_) {
        positionUs_ = 0;
        ended_ = false;
    }
    anchorUs_ = nowUs;
    state_ = LifecycleState::Playing;
    return true;
}

bool PlaybackClock::pause(int64_t nowUs) {
    if (state_ != LifecycleState::Playing) return false;
    advance(nowUs);
    if (positionUs_ >= durationUs_) {
        positionUs_ = durationUs_;
        ended_ = true;
    }
    state_ = LifecycleState::Paused;
    return true;
}

bool PlaybackClock::seek(int64_t positionUs, int64_t nowUs) {
    if (state_ == LifecycleState::Idle || state_ == LifecycleState::Stopped) return false;
    if (state_ == LifecycleState::Playing) advance(nowUs);
    positionUs_ = std::clamp<int64_t>(positionUs, 0, durationUs_);
    ended_ = positionUs_ >= durationUs_ &&
        (state_ == LifecycleState::Playing || state_ == LifecycleState::Paused);
    if (state_ == LifecycleState::Playing) {
        anchorUs_ = nowUs;
        if (positionUs_ >= durationUs_) {
            state_ = LifecycleState::Paused;
            ended_ = true;
        }
    }
    return true;
}

bool PlaybackClock::setSpeed(float speed, int64_t nowUs) {
    if (!std::isfinite(speed)) return false;
    if (state_ == LifecycleState::Idle || state_ == LifecycleState::Stopped) return false;
    if (state_ == LifecycleState::Playing) advance(nowUs);
    speed_ = std::clamp(speed, 0.1f, 8.0f);
    if (state_ == LifecycleState::Playing) anchorUs_ = nowUs;
    return true;
}

bool PlaybackClock::tick(int64_t nowUs) {
    if (state_ != LifecycleState::Playing) {
        return state_ == LifecycleState::Paused || state_ == LifecycleState::Loaded;
    }
    advance(nowUs);
    if (positionUs_ >= durationUs_) {
        positionUs_ = durationUs_;
        ended_ = true;
        state_ = LifecycleState::Paused;
    }
    return true;
}

bool PlaybackClock::stop() {
    if (state_ == LifecycleState::Idle || state_ == LifecycleState::Stopped) return false;
    state_ = LifecycleState::Stopped;
    positionUs_ = 0;
    anchorUs_ = 0;
    ended_ = false;
    return true;
}

void PlaybackClock::advance(int64_t nowUs) {
    if (state_ != LifecycleState::Playing) return;
    int64_t delta = nowUs - anchorUs_;
    if (delta < 0) delta = 0;
    const int64_t scaled = static_cast<int64_t>(static_cast<double>(delta) * speed_);
    const int64_t next = positionUs_ > std::numeric_limits<int64_t>::max() - scaled
        ? durationUs_ : positionUs_ + scaled;
    positionUs_ = std::clamp<int64_t>(next, 0, durationUs_);
    anchorUs_ = nowUs;
}

} // namespace rabbit::engine
