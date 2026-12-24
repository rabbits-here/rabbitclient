#pragma once

#include <cstddef>
#include <cstdint>
#include <map>
#include <string>
#include <tuple>
#include <vector>

namespace rabbit::engine {

constexpr uint64_t kMaxReplayFileBytes = 512ULL * 1024 * 1024;
constexpr size_t kMaxReplayEvents = 5000000;
constexpr size_t kMaxEventPayloadBytes = 1024 * 1024;
constexpr size_t kMaxHeaderBytes = 256 * 1024;
constexpr size_t kMaxCheckpoints = 1000000;
constexpr size_t kMaxSnapshotBytes = 4 * 1024 * 1024;

/** RBR1 event type codes (ReplayEventType ordinal + 1 in ReplayFormat.kt). */
enum class EventType : int {
    WorldBootstrap = 1,
    PlayerState = 2,
    EntitySpawn = 3,
    EntityDespawn = 4,
    EntityState = 5,
    BlockChange = 6,
    WorldState = 7,
    GameEvent = 8,
    CameraPose = 9,
    RecorderNote = 10,
};

struct RawEvent {
    int64_t timestampUs = 0;
    EventType type = EventType::GameEvent;
    std::string payload;
};

struct PlayerSample {
    int64_t timeUs = 0;
    float x = 0, y = 0, z = 0;
    float yaw = 0, pitch = 0;
    int dimension = 0;
};

struct WorldSample {
    int64_t timeUs = 0;
    int timeOfDay = 0;
    float rainLevel = 0;
    float lightningLevel = 0;
    int dimension = 0;
};

struct EntitySpawnEvent {
    int64_t timeUs = 0;
    std::string id;
    std::string type;
    bool hasPose = false;
    float x = 0, y = 0, z = 0;
    float yaw = 0, pitch = 0;
};

struct EntityDespawnEvent {
    int64_t timeUs = 0;
    std::string id;
};

struct EntityStateEvent {
    int64_t timeUs = 0;
    std::string id;
    bool hasPose = false;
    float x = 0, y = 0, z = 0;
    float yaw = 0, pitch = 0;
    int categories = 0;
    int hurtTime = 0;
};

struct BlockChangeEvent {
    enum class Action : uint8_t { Break, Place };
    int64_t timeUs = 0;
    Action action = Action::Break;
    int32_t x = 0, y = 0, z = 0;
    std::string block;
};

struct EntityKeyframe {
    int64_t timeUs = 0;
    bool hasPose = false;
    float x = 0, y = 0, z = 0;
    float yaw = 0, pitch = 0;
    int categories = 0;
    int hurtTime = 0;
};

struct EntityTrack {
    std::string id;
    std::string type;
    bool hasSpawn = false;
    int64_t spawnTimeUs = 0;
    std::vector<EntityKeyframe> keys;
    std::vector<int64_t> despawnTimes;
};

enum class ActionKind : uint8_t {
    Player,
    World,
    EntitySpawn,
    EntityState,
    EntityDespawn,
    BlockChange,
};

struct TimelineAction {
    int64_t timeUs = 0;
    uint64_t sequence = 0;
    ActionKind kind = ActionKind::Player;
    size_t index = 0;
};

struct Recording {
    std::string headerJson;
    int64_t durationUs = 0;
    std::vector<RawEvent> events;
    std::vector<TimelineAction> timeline;
    std::vector<PlayerSample> players;
    std::vector<WorldSample> worlds;
    std::vector<EntitySpawnEvent> spawns;
    std::vector<EntityDespawnEvent> despawns;
    std::vector<EntityStateEvent> entityStates;
    std::vector<BlockChangeEvent> blocks;
    std::vector<EntityTrack> entityTracks;
    size_t malformedEvents = 0;
};

struct ParseResult {
    bool ok = false;
    std::string error;
    Recording recording;
};

ParseResult parseRecordingBytes(const uint8_t* data, size_t size);
ParseResult parseRecordingFile(const std::string& path);

/** Player sample at timeUs, linearly interpolated. Yaw uses shortest angle. */
bool findPlayerSample(const Recording& recording, int64_t timeUs, PlayerSample& out);

/** World sample at timeUs, interpolated across midnight in 24000-tick time. */
bool findWorldSample(const Recording& recording, int64_t timeUs, WorldSample& out);

struct EntitySnapshot {
    std::string id;
    std::string type;
    float x = 0, y = 0, z = 0;
    float yaw = 0, pitch = 0;
    int categories = 0;
    int hurtTime = 0;
};

struct BlockKey {
    int32_t x = 0, y = 0, z = 0;
    bool operator<(const BlockKey& other) const {
        return std::tie(x, y, z) < std::tie(other.x, other.y, other.z);
    }
};

struct BlockState {
    BlockKey position;
    std::string block;
    BlockChangeEvent::Action action = BlockChangeEvent::Action::Break;
    int64_t timeUs = 0;
};

struct ReconstructionFrame {
    bool hasPlayer = false;
    PlayerSample player;
    bool hasWorld = false;
    WorldSample world;
    std::map<std::string, EntitySnapshot> entities;
    std::map<BlockKey, BlockState> blocks;
    std::vector<const BlockChangeEvent*> blockOrder;
};

/**
 * Produces the deterministic reconstruction target at timeUs.
 * Blocks are applied in recorded order; breaks become minecraft:air.
 * Entities are spawned, moved by interpolation, and removed at despawn time.
 */
void sampleReconstruction(const Recording& recording, int64_t timeUs, ReconstructionFrame& out);

enum class LifecycleState : uint8_t { Idle, Loaded, Playing, Paused, Stopped };

/** Testable playback transport. Time is passed in by the caller in microseconds. */
class PlaybackClock {
public:
    bool load(const Recording& recording);
    bool play(int64_t nowUs);
    bool pause(int64_t nowUs);
    bool seek(int64_t positionUs, int64_t nowUs);
    bool setSpeed(float speed, int64_t nowUs);
    bool tick(int64_t nowUs);
    bool stop();

    LifecycleState state() const { return state_; }
    int64_t positionUs() const { return positionUs_; }
    int64_t durationUs() const { return durationUs_; }
    float speed() const { return speed_; }
    bool ended() const { return ended_; }
    bool isPlaying() const { return state_ == LifecycleState::Playing; }
    bool isPaused() const { return state_ == LifecycleState::Paused; }
    bool isLoaded() const { return state_ == LifecycleState::Loaded; }

private:
    void advance(int64_t nowUs);

    LifecycleState state_ = LifecycleState::Idle;
    int64_t positionUs_ = 0;
    int64_t durationUs_ = 0;
    int64_t anchorUs_ = 0;
    float speed_ = 1.0f;
    bool ended_ = false;
};

} // namespace rabbit::engine
