#include "replay_engine.hpp"

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

using namespace rabbit::engine;

namespace {

int gFailures = 0;
int gChecks = 0;

#define CHECK(condition) do { \
    ++gChecks; \
    if (!(condition)) { \
        ++gFailures; \
        std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #condition); \
    } \
} while (0)

#define CHECK_NEAR(actual, expected, tolerance) do { \
    ++gChecks; \
    const double checkActual = static_cast<double>(actual); \
    const double checkExpected = static_cast<double>(expected); \
    if (std::fabs(checkActual - checkExpected) > (tolerance)) { \
        ++gFailures; \
        std::fprintf(stderr, "FAIL %s:%d: %s = %.6f, expected %.6f\n", __FILE__, __LINE__, \
                     #actual, checkActual, checkExpected); \
    } \
} while (0)

struct TestEvent {
    int64_t ts;
    int type;
    std::string payload;
};

void appendBe32(std::vector<uint8_t>& out, uint32_t value) {
    out.push_back(static_cast<uint8_t>(value >> 24));
    out.push_back(static_cast<uint8_t>(value >> 16));
    out.push_back(static_cast<uint8_t>(value >> 8));
    out.push_back(static_cast<uint8_t>(value));
}

void appendBe64(std::vector<uint8_t>& out, uint64_t value) {
    for (int shift = 56; shift >= 0; shift -= 8) out.push_back(static_cast<uint8_t>(value >> shift));
}

uint32_t crc32(const std::vector<uint8_t>& bytes) {
    uint32_t crc = 0xFFFFFFFFu;
    for (uint8_t byte : bytes) {
        uint32_t c = (crc ^ byte) & 0xff;
        for (int k = 0; k < 8; ++k) c = (c & 1) ? (0xEDB88320u ^ (c >> 1)) : (c >> 1);
        crc = (crc >> 8) ^ c;
    }
    return crc ^ 0xFFFFFFFFu;
}

std::vector<uint8_t> makeRbr(const std::vector<TestEvent>& events,
                             const std::string& header = "{\"app\":\"Rabbit Client\"}",
                             int64_t durationUs = -1) {
    std::vector<uint8_t> body;
    body.insert(body.end(), {'R', 'B', 'R', '1'});
    appendBe32(body, 1);
    appendBe32(body, static_cast<uint32_t>(header.size()));
    body.insert(body.end(), header.begin(), header.end());
    int64_t last = 0;
    for (const TestEvent& event : events) {
        appendBe64(body, static_cast<uint64_t>(event.ts));
        appendBe32(body, static_cast<uint32_t>(event.type));
        appendBe32(body, static_cast<uint32_t>(event.payload.size()));
        body.insert(body.end(), event.payload.begin(), event.payload.end());
        last = std::max(last, event.ts);
    }
    const uint64_t indexOffset = body.size();
    appendBe32(body, 0); // zero checkpoints
    const uint32_t checksum = crc32(body);
    appendBe64(body, indexOffset);
    appendBe32(body, static_cast<uint32_t>(events.size()));
    appendBe64(body, static_cast<uint64_t>(durationUs >= 0 ? durationUs : last));
    appendBe32(body, checksum);
    appendBe32(body, 0x52425245u);
    appendBe32(body, 0);
    return body;
}

ParseResult parse(const std::vector<uint8_t>& bytes) {
    return parseRecordingBytes(bytes.data(), bytes.size());
}

std::vector<TestEvent> mixedEvents() {
    return {
        {0, 1, "{\"seed\":42}"},
        {100000, 2, "{\"x\":0,\"y\":64,\"z\":0,\"yaw\":350,\"pitch\":10,\"dimension\":0}"},
        {100000, 7, "{\"timeOfDay\":100,\"rainLevel\":0,\"lightningLevel\":0,\"dimension\":0}"},
        {200000, 3, "{\"id\":\"e1\",\"type\":\"actor:0x1\"}"},
        {300000, 5, "{\"id\":\"e1\",\"x\":2,\"y\":64,\"z\":0,\"yaw\":10,\"pitch\":5,\"categories\":1,\"hurtTime\":0}"},
        {400000, 6, "{\"action\":\"place\",\"x\":1,\"y\":64,\"z\":2,\"block\":\"minecraft:stone\"}"},
        {500000, 2, "{\"x\":10,\"y\":64,\"z\":0,\"yaw\":10,\"pitch\":20,\"dimension\":0}"},
        {600000, 4, "{\"id\":\"e1\"}"},
        {700000, 6, "{\"action\":\"break\",\"x\":1,\"y\":64,\"z\":2,\"block\":\"minecraft:stone\"}"},
        {800000, 7, "{\"timeOfDay\":200,\"rainLevel\":1,\"lightningLevel\":0,\"dimension\":0}"},
        {900000, 10, "{\"note\":\"end\"}"},
    };
}

void testParsing() {
    const auto result = parse(makeRbr(mixedEvents()));
    CHECK(result.ok);
    CHECK(result.error.empty());
    const Recording& rec = result.recording;
    CHECK(rec.headerJson == "{\"app\":\"Rabbit Client\"}");
    CHECK(rec.events.size() == 11);
    CHECK(rec.durationUs == 900000);
    CHECK(rec.players.size() == 2);
    CHECK(rec.worlds.size() == 2);
    CHECK(rec.spawns.size() == 1);
    CHECK(rec.despawns.size() == 1);
    CHECK(rec.entityStates.size() == 1);
    CHECK(rec.blocks.size() == 2);
    CHECK(rec.malformedEvents == 0);
    CHECK(rec.timeline.size() == 9);
    CHECK(rec.events[0].type == EventType::WorldBootstrap);
    CHECK(rec.events[3].type == EventType::EntitySpawn);
    CHECK(rec.blocks[0].action == BlockChangeEvent::Action::Place);
    CHECK(rec.blocks[0].block == "minecraft:stone");

    const auto empty = parse(makeRbr({}));
    CHECK(empty.ok);
    CHECK(empty.recording.events.empty());
    CHECK(empty.recording.players.empty());
    CHECK(empty.recording.durationUs == 0);
}

void testEventOrdering() {
    const auto result = parse(makeRbr(mixedEvents()));
    CHECK(result.ok);
    const Recording& rec = result.recording;
    const std::vector<ActionKind> expected = {
        ActionKind::Player, ActionKind::World, ActionKind::EntitySpawn, ActionKind::EntityState,
        ActionKind::BlockChange, ActionKind::Player, ActionKind::EntityDespawn,
        ActionKind::BlockChange, ActionKind::World
    };
    CHECK(rec.timeline.size() == expected.size());
    for (size_t i = 0; i < expected.size() && i < rec.timeline.size(); ++i) {
        CHECK(rec.timeline[i].kind == expected[i]);
        CHECK(rec.timeline[i].sequence == i);
    }
    // Same-timestamp events keep file order.
    const auto same = parse(makeRbr({
        {1000, 3, "{\"id\":\"a\",\"type\":\"actor:0x1\"}"},
        {1000, 6, "{\"action\":\"place\",\"x\":1,\"y\":2,\"z\":3,\"block\":\"minecraft:dirt\"}"},
        {1000, 4, "{\"id\":\"a\"}"},
    }));
    CHECK(same.ok);
    CHECK(same.recording.timeline.size() == 3);
    CHECK(same.recording.timeline[0].kind == ActionKind::EntitySpawn);
    CHECK(same.recording.timeline[1].kind == ActionKind::BlockChange);
    CHECK(same.recording.timeline[2].kind == ActionKind::EntityDespawn);
}

void testPlayerInterpolation() {
    const auto result = parse(makeRbr(mixedEvents()));
    CHECK(result.ok);
    PlayerSample sample;
    CHECK(findPlayerSample(result.recording, 100000, sample));
    CHECK_NEAR(sample.x, 0, 0.001);
    CHECK_NEAR(sample.yaw, 350, 0.001);
    CHECK(findPlayerSample(result.recording, 300000, sample));
    CHECK_NEAR(sample.x, 5, 0.001);
    CHECK_NEAR(sample.pitch, 15, 0.001);
    CHECK_NEAR(std::fmod(sample.yaw + 360.0, 360.0), 0.0, 0.01); // 350 -> 10 across north, not through 180
    CHECK(findPlayerSample(result.recording, 0, sample));
    CHECK_NEAR(sample.x, 0, 0.001);
    CHECK(findPlayerSample(result.recording, 900000, sample));
    CHECK_NEAR(sample.x, 10, 0.001);
    CHECK(findPlayerSample(result.recording, 0, sample));
    Recording empty;
    CHECK(!findPlayerSample(empty, 0, sample));

    WorldSample world;
    CHECK(findWorldSample(result.recording, 450000, world));
    CHECK(world.timeOfDay == 150);
    CHECK_NEAR(world.rainLevel, 0.5, 0.001);
}

void testEntityReconstructionData() {
    const auto result = parse(makeRbr({
        {0, 3, "{\"id\":\"e1\",\"type\":\"actor:0x20\",\"x\":0,\"y\":64,\"z\":0,\"yaw\":0,\"pitch\":0}"},
        {1000000, 5, "{\"id\":\"e1\",\"x\":10,\"y\":66,\"z\":4,\"yaw\":90,\"pitch\":10,\"categories\":2,\"hurtTime\":1}"},
        {1000000, 3, "{\"id\":\"e2\",\"type\":\"actor:0x40\"}"},
        {2000000, 5, "{\"id\":\"e1\",\"x\":20,\"y\":64,\"z\":0,\"yaw\":180,\"pitch\":0,\"categories\":2,\"hurtTime\":0}"},
        {2000000, 5, "{\"id\":\"e2\",\"x\":5,\"y\":70,\"z\":5,\"yaw\":45,\"pitch\":0,\"categories\":4,\"hurtTime\":0}"},
        {3000000, 4, "{\"id\":\"e1\"}"},
    }));
    CHECK(result.ok);
    ReconstructionFrame frame;
    sampleReconstruction(result.recording, 500000, frame);
    CHECK(frame.entities.count("e1") == 1);
    const EntitySnapshot& half = frame.entities["e1"];
    CHECK_NEAR(half.x, 5, 0.001);
    CHECK_NEAR(half.y, 65, 0.001);
    CHECK_NEAR(half.z, 2, 0.001);
    CHECK_NEAR(half.yaw, 45, 0.01);
    CHECK(half.type == "actor:0x20");
    CHECK(half.categories == 0);

    sampleReconstruction(result.recording, 2500000, frame);
    CHECK(frame.entities.count("e1") == 1);
    CHECK_NEAR(frame.entities["e1"].x, 20, 0.001);
    CHECK(frame.entities.count("e2") == 1);
    CHECK_NEAR(frame.entities["e2"].x, 5, 0.001);

    sampleReconstruction(result.recording, 3000000, frame);
    CHECK(frame.entities.count("e1") == 0);
    CHECK(frame.entities.count("e2") == 1);

    sampleReconstruction(result.recording, 0, frame);
    CHECK(frame.entities.count("e1") == 1);
    CHECK_NEAR(frame.entities["e1"].x, 0, 0.001);
    // e2 spawn has no pose and no state before 2 s, so it has no reconstructable pose.
    CHECK(frame.entities.count("e2") == 0);
}

void testBlockReconstructionData() {
    const auto result = parse(makeRbr(mixedEvents()));
    CHECK(result.ok);
    ReconstructionFrame frame;
    sampleReconstruction(result.recording, 399999, frame);
    CHECK(frame.blocks.empty());
    CHECK(frame.blockOrder.empty());

    sampleReconstruction(result.recording, 400000, frame);
    CHECK(frame.blocks.size() == 1);
    const BlockKey key{1, 64, 2};
    CHECK(frame.blocks.count(key) == 1);
    CHECK(frame.blocks[key].action == BlockChangeEvent::Action::Place);
    CHECK(frame.blocks[key].block == "minecraft:stone");
    CHECK(frame.blocks[key].timeUs == 400000);
    CHECK(frame.blockOrder.size() == 1);

    sampleReconstruction(result.recording, 700000, frame);
    CHECK(frame.blocks[key].action == BlockChangeEvent::Action::Break);
    CHECK(frame.blocks[key].block == "minecraft:air");
    CHECK(frame.blocks[key].timeUs == 700000);
    CHECK(frame.blockOrder.size() == 2);
    CHECK(frame.blockOrder[0]->action == BlockChangeEvent::Action::Place);
    CHECK(frame.blockOrder[1]->action == BlockChangeEvent::Action::Break);

    // Seeking backwards recomputes the earlier block state from ordered events.
    sampleReconstruction(result.recording, 500000, frame);
    CHECK(frame.blocks[key].block == "minecraft:stone");
    CHECK(frame.blockOrder.size() == 1);
}

void testPlaybackLifecycle() {
    const auto parsed = parse(makeRbr(mixedEvents()));
    CHECK(parsed.ok);
    const Recording& rec = parsed.recording;
    PlaybackClock clock;
    CHECK(clock.state() == LifecycleState::Idle);
    CHECK(!clock.play(0));
    CHECK(!clock.pause(0));
    CHECK(!clock.seek(1000, 0));
    CHECK(!clock.setSpeed(1.0f, 0));
    CHECK(clock.load(rec));
    CHECK(clock.state() == LifecycleState::Loaded);
    CHECK(clock.positionUs() == 0);
    CHECK(clock.durationUs() == 900000);
    CHECK(clock.play(1000));
    CHECK(clock.state() == LifecycleState::Playing);
    CHECK(clock.tick(101000)); // 100 ms real time
    CHECK(clock.positionUs() == 100000);
    CHECK(clock.setSpeed(2.0f, 101000));
    CHECK(clock.tick(201000)); // 100 ms at 2x
    CHECK(clock.positionUs() == 300000);
    CHECK(clock.pause(251000)); // 50 ms at 2x
    CHECK(clock.state() == LifecycleState::Paused);
    CHECK(clock.positionUs() == 400000);
    CHECK(clock.tick(999999));
    CHECK(clock.positionUs() == 400000);
    CHECK(clock.seek(-50, 251000));
    CHECK(clock.positionUs() == 0);
    CHECK(clock.seek(9999999, 251000));
    CHECK(clock.positionUs() == 900000);
    CHECK(clock.play(251000)); // restart from end
    CHECK(clock.positionUs() == 0);
    CHECK(clock.state() == LifecycleState::Playing);
    CHECK(clock.tick(251000 + 2000000));
    CHECK(clock.positionUs() == 900000);
    CHECK(clock.state() == LifecycleState::Paused);
    CHECK(clock.ended());
    CHECK(clock.play(4000000));
    CHECK(clock.state() == LifecycleState::Playing);
    CHECK(!clock.setSpeed(NAN, 4000000));
    CHECK(clock.setSpeed(1000.0f, 4000000));
    CHECK_NEAR(clock.speed(), 8.0, 0.0001);
    CHECK(clock.stop());
    CHECK(clock.state() == LifecycleState::Stopped);
    CHECK(!clock.stop());
    CHECK(!clock.play(5000000));
    CHECK(clock.load(rec));
    CHECK(clock.state() == LifecycleState::Loaded);
}

void testCorruptRecordings() {
    auto checkFails = [](std::vector<uint8_t> bytes, const char* label) {
        const auto result = parse(bytes);
        if (result.ok) std::fprintf(stderr, "Expected failure: %s\n", label);
        CHECK(!result.ok);
        CHECK(!result.error.empty());
    };
    auto base = makeRbr(mixedEvents());

    auto badMagic = base;
    badMagic[0] = 'X';
    checkFails(badMagic, "bad magic");

    auto badVersion = base;
    badVersion[7] = 2;
    checkFails(badVersion, "bad version");

    auto badChecksum = base;
    badChecksum[30] ^= 0x55;
    checkFails(badChecksum, "bad checksum");

    auto badTrailer = base;
    badTrailer[base.size() - 8] = 0;
    checkFails(badTrailer, "bad trailer magic");

    auto truncated = base;
    truncated.resize(truncated.size() - 10);
    checkFails(truncated, "truncated file");

    auto tooSmall = std::vector<uint8_t>{1, 2, 3};
    checkFails(tooSmall, "too small");

    auto countMismatch = base;
    // eventCount is at size - 24, big-endian.
    countMismatch[countMismatch.size() - 24] = 0;
    countMismatch[countMismatch.size() - 23] = 0;
    countMismatch[countMismatch.size() - 22] = 0;
    countMismatch[countMismatch.size() - 21] = 3;
    checkFails(countMismatch, "event count mismatch");

    auto badIndex = base;
    // Set indexOffset to an impossible offset (trailer is not covered by checksum).
    const uint64_t badOffset = base.size() - 10;
    for (int i = 0; i < 8; ++i) {
        badIndex[base.size() - 32 + i] = static_cast<uint8_t>(badOffset >> (56 - i * 8));
    }
    checkFails(badIndex, "bad index offset");

    checkFails(makeRbr({{2000, 2, "{\"x\":0,\"y\":0,\"z\":0}"},
                        {1000, 2, "{\"x\":1,\"y\":0,\"z\":0}"}}), "unordered events");
    checkFails(makeRbr({{1000, 99, "{}"}}), "unknown type code");
    const auto nullResult = parseRecordingBytes(nullptr, 100);
    CHECK(!nullResult.ok);
    CHECK(!nullResult.error.empty());
}

void testMalformedPayloadsAreSkipped() {
    const auto result = parse(makeRbr({
        {0, 2, "{\"x\":\"bad\",\"y\":1,\"z\":2}"},
        {1000, 3, "{\"id\":\"\",\"type\":\"actor:0x1\"}"},
        {2000, 6, "{\"action\":\"explode\",\"x\":1,\"y\":2,\"z\":3}"},
        {3000, 2, "{\"x\":1,\"y\":2,\"z\":3}"},
    }));
    CHECK(result.ok);
    CHECK(result.recording.malformedEvents == 3);
    CHECK(result.recording.players.size() == 1);
    CHECK(result.recording.timeline.size() == 1);
}

} // namespace

int main() {
    testParsing();
    testEventOrdering();
    testPlayerInterpolation();
    testEntityReconstructionData();
    testBlockReconstructionData();
    testPlaybackLifecycle();
    testCorruptRecordings();
    testMalformedPayloadsAreSkipped();
    if (gFailures == 0) {
        std::printf("rabbit_replay_native_tests: %d checks passed\n", gChecks);
        return 0;
    }
    std::fprintf(stderr, "rabbit_replay_native_tests: %d of %d checks failed\n", gFailures, gChecks);
    return 1;
}
