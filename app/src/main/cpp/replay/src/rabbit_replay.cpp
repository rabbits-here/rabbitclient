#include "rabbit_replay.hpp"

#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <elf.h>
#include <fcntl.h>
#include <link.h>
#include <map>
#include <mutex>
#include <set>
#include <sstream>
#include <string>
#include <sys/stat.h>
#include <unistd.h>
#include <unordered_map>
#include <vector>

#include <android/log.h>
#include "pl/Gloss.h"

#define RLOG(level, ...) __android_log_print(ANDROID_LOG_##level, "RabbitReplay", __VA_ARGS__)

// ---------------------------------------------------------------------------
// Signature rules
//
// Adapted from QYCottage/BedrockTools v1.5.18 (MIT License), src/sdk/memory/
// Signatures.cpp. Only the signatures needed by ReplayCore are included.
// ---------------------------------------------------------------------------

namespace {

constexpr const char* kTargetMinecraftVersion = "1.26.71";
constexpr const char* kReplayTmpPartialSuffix = ".rbr.partial";
constexpr int64_t kRecordIntervalUs = 100000;       // 10 Hz pose samples
constexpr int64_t kWorldIntervalUs = 1000000;      // 1 Hz world state
constexpr int64_t kEntityIntervalUs = 250000;      // 4 Hz nearby actors
constexpr size_t kMaxReplayEvents = 5000000;
constexpr size_t kMaxEventPayload = 1024 * 1024;

struct SigRule {
    const char* name;
    const char* pattern;
    int adjustment;
    bool required;
};

// The signatures and their -36/-32 adjustments come from BedrockTools v1.5.18.
constexpr SigRule kRules[] = {
    {"ClientInstanceUpdate", "59 D0 3B D5 ? ? ? 52 F5 03 02 2A 28 17 40 F9 F4 03 01 2A F3 03 00 AA", -36, true},
    {"ClientInstanceGetLocalPlayer", "? ? ? D1 ? ? ? A9 ? ? ? F9 ? ? ? 91 53 D0 3B D5 E8 03 00 AA ? ? ? 91 ? ? ? F9 ? ? ? 91 ? ? ? F8 ? ? ? ? ? ? ? 91 ? ? ? ? ? ? ? 36 ? ? ? 91 ? ? ? 52 ? ? ? ? ? ? ? ? E0 03 1F AA ? ? ? F9 ? ? ? F8 1F 01 09 EB ? ? ? 54 ? ? ? A9 ? ? ? F9 ? ? ? 91 C0 03 5F D6 ? ? ? ? C0 03 5F D6 C0 03 5F D6 ? ? ? A9 ? ? ? F9", 0, true},
    {"Time", "? ? ? F9 08 51 46 F9 00 01 3F D6 08 00 40 F9 09 0D 40 F9 E8 03 00 91 20 01 3F D6 E8 03 40 F9", -32, true},
    {"SetTime", "? ? ? D1 ? ? ? A9 ? ? ? A9 ? ? ? 91 54 D0 3B D5 F3 03 01 2A ? ? ? F9 ? ? ? F8 ? ? ? F9 ? ? ? F9 00 01 3F D6 ? ? ? F9", 0, false},
    {"ActorFetchNearbyActorsSorted", "? ? ? D1 ? ? ? A9 ? ? ? A9 ? ? ? A9 ? ? ? A9 ? ? ? A9 ? ? ? A9 ? ? ? 91 5B D0 3B D5 F3 03 08 AA F5 03 02 2A ? ? ? F9", 0, true},
    {"BlockSourceGetBlock", "? ? ? D1 ? ? ? A9 ? ? ? A9 ? ? ? A9 ? ? ? 91 56 D0 3B D5 ? ? ? F9 ? ? ? F9 ? ? ? B9 ? ? ? 79 1F 01 09 6B ? ? ? 54 ? ? ? 79 F3 03 00 AA 1F 01 09 6B ? ? ? 54 E0 03 00 91 F4 03 01 AA ? ? ? ?", 0, true},
    {"BlockSourceGetDimensionId", "? ? ? F9 ? ? ? F9 ? ? ? F9 20 00 1F D6 ? ? ? F9 C0 03 5F D6 ? ? ? A9 ? ? ? F9 ? ? ? A9 FD 03 00 91", 0, false},
    {"LocalPlayerApplyTurnDelta", "? ? ? D1 ? ? ? 6D ? ? ? A9 ? ? ? A9 ? ? ? A9 ? ? ? A9 ? ? ? 91 56 D0 3B D5 F3 03 00 AA F4 03 01 AA", 0, false},
    {"GameModeStartDestroyBlock", "? ? ? D1 ? ? ? A9 ? ? ? F9 ? ? ? A9 ? ? ? A9 ? ? ? A9 ? ? ? 91 59 D0 3B D5 F4 03 00 AA F5 03 03 AA ? ? ? F9 F6 03 02 2A", 0, false},
    {"GameModeStopDestroyBlock", "? ? ? A9 ? ? ? F9 FD 03 00 91 F3 03 00 AA ? ? ? F9 ? ? ? BD ? ? ? F9 ? ? ? F9", 0, false},
    {"GameModeStartBuildBlock", "? ? ? F9 ? ? ? B9 E4 03 1F 2A ? ? ? F9 A0 00 1F D6 ? ? ? D1 ? ? ? A9 ? ? ? F9", 0, false},
    {"SurvivalModeStartDestroyBlock", "? ? ? 39 ? ? ? 34 ? ? ? ? ? ? ? 39 ? ? ? 34 ? ? ? A9 FD 03 00 91 E1 03 1F 2A ? ? ? ? E0 03 1F 2A ? ? ? A8 C0 03 5F D6 ? ? ? ? ? ? ? D1", 0, false},
    {"SurvivalModeStartBuildBlock", "? ? ? 39 ? ? ? 34 ? ? ? ? 08 ? ? 39 ? ? ? 34 FD 7B BF A9 FD 03 00 91 E1 03 1F 2A ? ? ? ? E0 03 1F 2A FD 7B C1 A8 C0 03 5F D6 08 00 40 F9", 0, false},
};

struct CompiledPattern {
    std::string name;
    std::vector<int> bytes; // -1 = wildcard
    bool hasAnchor = false;
    size_t anchorOffset = 0;
    uint32_t anchor = 0;
    int adjustment = 0;
    bool required = false;
};

bool compilePattern(const SigRule& rule, CompiledPattern& out) {
    out.name = rule.name;
    out.adjustment = rule.adjustment;
    out.required = rule.required;
    out.bytes.clear();
    std::istringstream stream(rule.pattern);
    std::string token;
    while (stream >> token) {
        if (token == "?") {
            out.bytes.push_back(-1);
        } else {
            unsigned value = 0;
            if (std::sscanf(token.c_str(), "%x", &value) != 1 || value > 0xff) return false;
            out.bytes.push_back(static_cast<int>(value));
        }
    }
    if (out.bytes.size() < 4) return false;
    for (size_t i = 0; i + 4 <= out.bytes.size(); i += 4) {
        if (out.bytes[i] >= 0 && out.bytes[i + 1] >= 0 && out.bytes[i + 2] >= 0 && out.bytes[i + 3] >= 0) {
            out.anchorOffset = i;
            out.anchor = static_cast<uint32_t>(out.bytes[i]) |
                (static_cast<uint32_t>(out.bytes[i + 1]) << 8) |
                (static_cast<uint32_t>(out.bytes[i + 2]) << 16) |
                (static_cast<uint32_t>(out.bytes[i + 3]) << 24);
            out.hasAnchor = true;
            break;
        }
    }
    return out.hasAnchor;
}

struct ResolvedSignatures {
    std::unordered_map<std::string, uintptr_t> addresses;
    std::string missingRequired;
    std::string missingOptional;
    std::string duplicate;
};

ResolvedSignatures resolveSignatures() {
    ResolvedSignatures result;
    std::vector<CompiledPattern> patterns;
    for (const auto& rule : kRules) {
        CompiledPattern pattern;
        if (compilePattern(rule, pattern)) patterns.push_back(std::move(pattern));
    }
    std::array<std::vector<size_t>, 65536> buckets;
    auto bucketOf = [](uint32_t word) -> uint16_t {
        return static_cast<uint16_t>(word ^ (word >> 16));
    };
    for (size_t i = 0; i < patterns.size(); ++i) {
        buckets[bucketOf(patterns[i].anchor)].push_back(i);
    }
    std::vector<uintptr_t> found(patterns.size(), 0);
    std::vector<int> hits(patterns.size(), 0);

    struct Scan {
        std::vector<CompiledPattern>* patterns;
        std::array<std::vector<size_t>, 65536>* buckets;
        std::vector<uintptr_t>* found;
        std::vector<int>* hits;
        bool matched = false;
    } scan{&patterns, &buckets, &found, &hits};

    dl_iterate_phdr([](dl_phdr_info* info, size_t, void* data) -> int {
        auto* scan = static_cast<Scan*>(data);
        const std::string_view path = info->dlpi_name ? info->dlpi_name : "";
        const auto filename = path.substr(path.find_last_of('/') + 1);
        if (filename != "libminecraftpe.so") return 0;
        scan->matched = true;
        for (ElfW(Half) index = 0; index < info->dlpi_phnum; ++index) {
            const auto& header = info->dlpi_phdr[index];
            if (header.p_type != PT_LOAD || (header.p_flags & (PF_X | PF_R)) != (PF_X | PF_R)) continue;
            const uintptr_t start = info->dlpi_addr + header.p_vaddr;
            const auto* bytes = reinterpret_cast<const uint8_t*>(start);
            const size_t size = header.p_filesz;
            const size_t alignment = (4 - (start % 4)) % 4;
            for (size_t offset = alignment; offset + 4 <= size; offset += 4) {
                uint32_t word;
                std::memcpy(&word, bytes + offset, sizeof(word));
                const auto& candidates = (*scan->buckets)[word ^ (word >> 16)];
                for (size_t index : candidates) {
                    const auto& pattern = (*scan->patterns)[index];
                    if (offset < pattern.anchorOffset) continue;
                    const size_t first = offset - pattern.anchorOffset;
                    if (pattern.bytes.size() > size - first) continue;
                    bool ok = true;
                    for (size_t i = 0; i < pattern.bytes.size(); ++i) {
                        if (pattern.bytes[i] >= 0 && bytes[first + i] != static_cast<uint8_t>(pattern.bytes[i])) {
                            ok = false;
                            break;
                        }
                    }
                    if (!ok) continue;
                    const int64_t adjusted = static_cast<int64_t>(first) + pattern.adjustment;
                    if (adjusted < 0 || static_cast<size_t>(adjusted) + 4 > size || adjusted % 4 != 0) continue;
                    const uintptr_t address = start + static_cast<uintptr_t>(adjusted);
                    (*scan->hits)[index]++;
                    (*scan->found)[index] = address;
                }
            }
        }
        return 1;
    }, &scan);

    if (!scan.matched) {
        for (const auto& rule : kRules) {
            if (rule.required) {
                if (!result.missingRequired.empty()) result.missingRequired += ", ";
                result.missingRequired += rule.name;
            }
        }
        return result;
    }
    for (size_t i = 0; i < patterns.size(); ++i) {
        const auto& pattern = patterns[i];
        if (hits[i] == 1 && found[i] != 0) {
            result.addresses[pattern.name] = found[i];
        } else if (hits[i] > 1) {
            if (!result.duplicate.empty()) result.duplicate += ", ";
            result.duplicate += pattern.name;
            if (pattern.required) {
                if (!result.missingRequired.empty()) result.missingRequired += ", ";
                result.missingRequired += pattern.name;
            }
        } else if (pattern.required) {
            if (!result.missingRequired.empty()) result.missingRequired += ", ";
            result.missingRequired += pattern.name;
        } else {
            if (!result.missingOptional.empty()) result.missingOptional += ", ";
            result.missingOptional += pattern.name;
        }
    }
    return result;
}

bool addressInExecutableMinecraft(uintptr_t address) {
    if (address < 0x10000) return false;
    struct Check {
        uintptr_t address;
        bool found = false;
    } check{address};
    dl_iterate_phdr([](dl_phdr_info* info, size_t, void* data) -> int {
        auto* check = static_cast<Check*>(data);
        const std::string_view path = info->dlpi_name ? info->dlpi_name : "";
        const auto filename = path.substr(path.find_last_of('/') + 1);
        if (filename != "libminecraftpe.so") return 0;
        for (ElfW(Half) index = 0; index < info->dlpi_phnum; ++index) {
            const auto& header = info->dlpi_phdr[index];
            if (header.p_type != PT_LOAD || !(header.p_flags & PF_X)) continue;
            const uintptr_t start = info->dlpi_addr + header.p_vaddr;
            const uintptr_t end = start + header.p_filesz;
            if (check->address >= start && check->address < end) {
                check->found = true;
                break;
            }
        }
        return 1;
    }, &check);
    return check.found;
}

// ---------------------------------------------------------------------------
// RBR1 writer and reader (same binary layout as ReplayFormat.kt)
// ---------------------------------------------------------------------------

uint32_t* crcTable() {
    static uint32_t table[256];
    static std::once_flag once;
    std::call_once(once, [] {
        for (uint32_t i = 0; i < 256; ++i) {
            uint32_t c = i;
            for (int k = 0; k < 8; ++k) c = (c & 1) ? (0xEDB88320u ^ (c >> 1)) : (c >> 1);
            table[i] = c;
        }
    });
    return table;
}

uint32_t crcUpdate(uint32_t crc, const uint8_t* data, size_t size) {
    const uint32_t* table = crcTable();
    for (size_t i = 0; i < size; ++i) crc = table[(crc ^ data[i]) & 0xff] ^ (crc >> 8);
    return crc;
}

uint32_t crcFinish(uint32_t crc) { return crc ^ 0xFFFFFFFFu; }
uint32_t crcStart() { return 0xFFFFFFFFu; }

void appendBe(std::vector<uint8_t>& out, uint32_t value) {
    out.push_back(static_cast<uint8_t>(value >> 24));
    out.push_back(static_cast<uint8_t>(value >> 16));
    out.push_back(static_cast<uint8_t>(value >> 8));
    out.push_back(static_cast<uint8_t>(value));
}
void appendBe64(std::vector<uint8_t>& out, uint64_t value) {
    for (int shift = 56; shift >= 0; shift -= 8) out.push_back(static_cast<uint8_t>(value >> shift));
}

uint64_t readBe64(const uint8_t* p) {
    uint64_t value = 0;
    for (int i = 0; i < 8; ++i) value = (value << 8) | p[i];
    return value;
}
uint32_t readBe32(const uint8_t* p) {
    return (static_cast<uint32_t>(p[0]) << 24) | (static_cast<uint32_t>(p[1]) << 16) |
        (static_cast<uint32_t>(p[2]) << 8) | static_cast<uint32_t>(p[3]);
}

class RbrWriter {
public:
    ~RbrWriter() { abort(); }

    bool open(const std::string& target, const std::string& headerJson) {
        abort();
        target_ = target;
        partial_ = target + kReplayTmpPartialSuffix;
        if (target.size() < 4 || target.compare(target.size() - 4, 4, ".rbr") != 0) return false;
        if (headerJson.empty() || headerJson.size() > 256 * 1024) return false;
        ::unlink(partial_.c_str());
        file_ = ::fopen(partial_.c_str(), "wb");
        if (!file_) return false;
        crc_ = crcStart();
        bytesWritten_ = 0;
        events_ = 0;
        lastTimestamp_ = -1;
        failed_ = false;
        if (!raw("RBR1", 4)) { abort(); return false; }
        std::vector<uint8_t> prefix;
        appendBe(prefix, 1);
        appendBe(prefix, static_cast<uint32_t>(headerJson.size()));
        if (!raw(prefix.data(), prefix.size()) || !raw(headerJson.data(), headerJson.size())) {
            abort();
            return false;
        }
        return true;
    }

    bool append(int64_t timestampUs, int typeCode, const std::string& payload) {
        if (!file_ || failed_ || events_ >= static_cast<int>(kMaxReplayEvents) ||
            payload.size() > kMaxEventPayload || timestampUs < 0 || timestampUs < lastTimestamp_) {
            return false;
        }
        std::vector<uint8_t> record;
        record.reserve(16 + payload.size());
        appendBe64(record, static_cast<uint64_t>(timestampUs));
        appendBe(record, static_cast<uint32_t>(typeCode));
        appendBe(record, static_cast<uint32_t>(payload.size()));
        if (!raw(record.data(), record.size())) return false;
        if (!raw(payload.data(), payload.size())) return false;
        lastTimestamp_ = timestampUs;
        events_++;
        return true;
    }

    bool finish() {
        if (!file_ || failed_) { abort(); return false; }
        const uint64_t indexOffset = bytesWritten_;
        std::vector<uint8_t> index;
        appendBe(index, 0); // zero checkpoints
        if (!raw(index.data(), index.size())) { abort(); return false; }
        const uint32_t checksum = crcFinish(crc_);
        const uint64_t durationUs = events_ == 0 ? 0 : static_cast<uint64_t>(std::max<int64_t>(lastTimestamp_, 0));
        std::vector<uint8_t> trailer;
        appendBe64(trailer, indexOffset);
        appendBe(trailer, static_cast<uint32_t>(events_));
        appendBe64(trailer, durationUs);
        appendBe(trailer, checksum);
        appendBe(trailer, 0x52425245u); // RBRE
        appendBe(trailer, 0);
        // The trailer itself is not covered by the checksum (matches ReplayFormat.kt).
        if (std::fwrite(trailer.data(), 1, trailer.size(), file_) != trailer.size() ||
            std::fflush(file_) != 0) { abort(); return false; }
        ::fsync(::fileno(file_));
        if (::fclose(file_) != 0) { file_ = nullptr; abort(); return false; }
        file_ = nullptr;
        if (::rename(partial_.c_str(), target_.c_str()) != 0) {
            ::unlink(partial_.c_str());
            return false;
        }
        eventsAtFinish_ = events_;
        return true;
    }

    void abort() {
        if (file_) {
            std::fclose(file_);
            file_ = nullptr;
            ::unlink(partial_.c_str());
        }
    }

    bool isOpen() const { return file_ != nullptr; }
    int events() const { return events_; }
    int64_t durationUs() const { return events_ == 0 ? 0 : std::max<int64_t>(lastTimestamp_, 0); }

private:
    bool raw(const void* data, size_t size) {
        if (!file_ || size == 0) return true;
        if (std::fwrite(data, 1, size, file_) != size) {
            failed_ = true;
            return false;
        }
        crc_ = crcUpdate(crc_, static_cast<const uint8_t*>(data), size);
        bytesWritten_ += size;
        return true;
    }

    std::string target_;
    std::string partial_;
    FILE* file_ = nullptr;
    uint32_t crc_ = 0;
    uint64_t bytesWritten_ = 0;
    int events_ = 0;
    int eventsAtFinish_ = 0;
    int64_t lastTimestamp_ = 0;
    bool failed_ = false;
};

bool flatNumber(const std::string& json, const char* key, double& out) {
    const std::string token = std::string("\"") + key + "\":";
    size_t pos = json.find(token);
    if (pos == std::string::npos) return false;
    pos += token.size();
    while (pos < json.size() && (json[pos] == ' ' || json[pos] == '\t')) ++pos;
    char* end = nullptr;
    const double value = std::strtod(json.c_str() + pos, &end);
    if (end == json.c_str() + pos || !std::isfinite(value)) return false;
    out = value;
    return true;
}

std::string escapeJson(const std::string& input) {
    std::string out;
    out.reserve(input.size() + 8);
    for (char c : input) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (static_cast<unsigned char>(c) < 0x20) {
                    char buffer[8];
                    std::snprintf(buffer, sizeof(buffer), "\\u%04x", static_cast<unsigned char>(c));
                    out += buffer;
                } else {
                    out.push_back(c);
                }
        }
    }
    return out;
}

std::string formatFloat(double value) {
    char buffer[48];
    std::snprintf(buffer, sizeof(buffer), "%.4f", value);
    return buffer;
}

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

struct PlaybackData {
    std::string path;
    std::vector<PlayerSample> players;
    std::vector<WorldSample> worlds;
    int64_t durationUs = 0;
};

bool readPlaybackFile(const std::string& path, PlaybackData& out, std::string& error) {
    out = PlaybackData{};
    out.path = path;
    struct stat st{};
    if (::stat(path.c_str(), &st) != 0 || !S_ISREG(st.st_mode)) {
        error = "Replay file does not exist";
        return false;
    }
    if (st.st_size < 44 || st.st_size > 512LL * 1024 * 1024) {
        error = "Replay file size is invalid";
        return false;
    }
    FILE* file = ::fopen(path.c_str(), "rb");
    if (!file) {
        error = "Could not open replay file";
        return false;
    }
    std::vector<uint8_t> bytes(static_cast<size_t>(st.st_size));
    const bool readOk = std::fread(bytes.data(), 1, bytes.size(), file) == bytes.size();
    std::fclose(file);
    if (!readOk) {
        error = "Could not read replay file";
        return false;
    }
    if (std::memcmp(bytes.data(), "RBR1", 4) != 0 || readBe32(bytes.data() + 4) != 1) {
        error = "Not a Rabbit RBR1 replay";
        return false;
    }
    const uint32_t headerLength = readBe32(bytes.data() + 8);
    if (headerLength == 0 || headerLength > 256 * 1024 || 12ULL + headerLength + 32ULL > bytes.size()) {
        error = "Replay header is invalid";
        return false;
    }
    const uint64_t indexOffset = readBe64(bytes.data() + bytes.size() - 32);
    const uint32_t eventCount = readBe32(bytes.data() + bytes.size() - 24);
    const int64_t durationUs = static_cast<int64_t>(readBe64(bytes.data() + bytes.size() - 20));
    const uint32_t expectedChecksum = readBe32(bytes.data() + bytes.size() - 12);
    const uint32_t trailerMagic = readBe32(bytes.data() + bytes.size() - 8);
    if (trailerMagic != 0x52425245u || eventCount > kMaxReplayEvents || durationUs < 0) {
        error = "Replay trailer is invalid";
        return false;
    }
    const uint32_t actualChecksum = crcFinish(crcUpdate(crcStart(), bytes.data(), bytes.size() - 32));
    if (actualChecksum != expectedChecksum) {
        error = "Replay checksum does not match";
        return false;
    }
    const uint64_t eventsStart = 12ULL + headerLength;
    if (indexOffset < eventsStart || indexOffset > bytes.size() - 32ULL) {
        error = "Replay index is invalid";
        return false;
    }
    size_t pos = static_cast<size_t>(eventsStart);
    uint32_t parsed = 0;
    int64_t previousTime = -1;
    int64_t lastEventTs = 0;
    while (pos + 16 <= indexOffset && parsed < eventCount) {
        const int64_t ts = static_cast<int64_t>(readBe64(bytes.data() + pos));
        const int type = static_cast<int>(readBe32(bytes.data() + pos + 8));
        const uint32_t length = readBe32(bytes.data() + pos + 12);
        pos += 16;
        if (ts < 0 || ts < previousTime || length > kMaxEventPayload || pos + length > indexOffset) {
            error = "Replay event record is damaged";
            return false;
        }
        previousTime = ts;
        lastEventTs = std::max(lastEventTs, ts);
        const std::string payload(reinterpret_cast<const char*>(bytes.data() + pos), length);
        pos += length;
        parsed++;
        if (type == 2) { // PLAYER_STATE
            PlayerSample sample;
            sample.timeUs = ts;
            double value = 0;
            if (!flatNumber(payload, "x", value)) continue;
            sample.x = static_cast<float>(value);
            if (!flatNumber(payload, "y", value)) continue;
            sample.y = static_cast<float>(value);
            if (!flatNumber(payload, "z", value)) continue;
            sample.z = static_cast<float>(value);
            if (flatNumber(payload, "yaw", value)) sample.yaw = static_cast<float>(value);
            if (flatNumber(payload, "pitch", value)) sample.pitch = static_cast<float>(value);
            if (flatNumber(payload, "dimension", value)) sample.dimension = static_cast<int>(value);
            out.players.push_back(sample);
        } else if (type == 7) { // WORLD_STATE
            WorldSample sample;
            sample.timeUs = ts;
            double value = 0;
            if (flatNumber(payload, "timeOfDay", value)) sample.timeOfDay = static_cast<int>(value);
            if (flatNumber(payload, "rainLevel", value)) sample.rainLevel = static_cast<float>(value);
            if (flatNumber(payload, "lightningLevel", value)) sample.lightningLevel = static_cast<float>(value);
            if (flatNumber(payload, "dimension", value)) sample.dimension = static_cast<int>(value);
            out.worlds.push_back(sample);
        }
    }
    if (parsed != eventCount) {
        error = "Replay event count does not match the trailer";
        return false;
    }
    if (out.players.empty()) {
        error = "Replay has no player position samples to play";
        return false;
    }
    out.durationUs = std::max<int64_t>({durationUs, out.players.back().timeUs, lastEventTs});
    return true;
}

float lerpAngleDegrees(float from, float to, double fraction) {
    double delta = std::fmod(static_cast<double>(to) - static_cast<double>(from) + 540.0, 360.0) - 180.0;
    return static_cast<float>(from + delta * fraction);
}

const PlayerSample* findPlayerSample(const PlaybackData& data, int64_t timeUs, PlayerSample& interpolated) {
    if (data.players.empty()) return nullptr;
    if (timeUs <= data.players.front().timeUs) {
        interpolated = data.players.front();
        interpolated.timeUs = timeUs;
        return &interpolated;
    }
    if (timeUs >= data.players.back().timeUs) {
        interpolated = data.players.back();
        interpolated.timeUs = timeUs;
        return &interpolated;
    }
    auto it = std::upper_bound(data.players.begin(), data.players.end(), timeUs,
        [](int64_t t, const PlayerSample& sample) { return t < sample.timeUs; });
    if (it == data.players.begin() || it == data.players.end()) return &data.players.back();
    const PlayerSample& b = *it;
    const PlayerSample& a = *(it - 1);
    const double span = static_cast<double>(b.timeUs - a.timeUs);
    const double f = span <= 0 ? 0.0 : static_cast<double>(timeUs - a.timeUs) / span;
    interpolated = a;
    interpolated.timeUs = timeUs;
    interpolated.x = static_cast<float>(a.x + (b.x - a.x) * f);
    interpolated.y = static_cast<float>(a.y + (b.y - a.y) * f);
    interpolated.z = static_cast<float>(a.z + (b.z - a.z) * f);
    interpolated.yaw = lerpAngleDegrees(a.yaw, b.yaw, f);
    interpolated.pitch = static_cast<float>(a.pitch + (b.pitch - a.pitch) * f);
    interpolated.dimension = b.dimension;
    return &interpolated;
}

bool findWorldSample(const PlaybackData& data, int64_t timeUs, WorldSample& out) {
    if (data.worlds.empty()) return false;
    if (timeUs <= data.worlds.front().timeUs) { out = data.worlds.front(); out.timeUs = timeUs; return true; }
    if (timeUs >= data.worlds.back().timeUs) { out = data.worlds.back(); out.timeUs = timeUs; return true; }
    auto it = std::upper_bound(data.worlds.begin(), data.worlds.end(), timeUs,
        [](int64_t t, const WorldSample& sample) { return t < sample.timeUs; });
    if (it == data.worlds.begin() || it == data.worlds.end()) { out = data.worlds.back(); return true; }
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

// ---------------------------------------------------------------------------
// Minimal memory access for the hook set (offsets from BedrockTools v1.5.18)
// ---------------------------------------------------------------------------

template <typename T>
bool readMemory(uintptr_t address, T& value) {
    if (address < 0x10000 || address > 0x00007FFFFFFFFFFFULL) return false;
    std::memcpy(&value, reinterpret_cast<const void*>(address), sizeof(T));
    return true;
}
bool readRaw(const void* pointer, void* out, size_t size) {
    const uintptr_t address = reinterpret_cast<uintptr_t>(pointer);
    if (!pointer || address < 0x10000 || address > 0x00007FFFFFFFFFFFULL) return false;
    std::memcpy(out, pointer, size);
    return true;
}
template <typename T>
bool writeMemory(uintptr_t address, const T& value) {
    if (address < 0x10000 || address > 0x00007FFFFFFFFFFFULL) return false;
    std::memcpy(reinterpret_cast<void*>(address), &value, sizeof(T));
    return true;
}

constexpr size_t kOffActorStateVector = 0x230;
constexpr size_t kOffActorRotation = 0x240;
constexpr size_t kOffActorLevel = 0x1F0;
constexpr size_t kOffActorDimension = 0x1E0;
constexpr size_t kOffActorHurtTime = 0x1B4;
constexpr size_t kOffActorCategories = 0x228;
constexpr size_t kOffDimensionBlockSource = 208;
constexpr size_t kOffDimensionWeather = 0x1B8;
constexpr size_t kOffBlockType = 0x68;
constexpr size_t kOffBlockTypeNameInfo = 0x88;
constexpr size_t kOffNameInfoFullName = 0x48;
constexpr size_t kOffHashedStringKind = 0x20;
constexpr size_t kOffHashedStringData = 0x8;

struct Vec3Raw { float x, y, z; };
struct Vec2Raw { float x, y; };
static_assert(sizeof(Vec3Raw) == 0x0C, "Vec3 ABI must match BedrockTools sdk::Vec3");
static_assert(sizeof(Vec2Raw) == 0x08, "Vec2 ABI must match BedrockTools sdk::Vec2");
struct BlockPosRaw { int32_t x, y, z; };
static_assert(sizeof(BlockPosRaw) == 0x0C, "BlockPos ABI must match BedrockTools sdk::BlockPos");

} // namespace

// Weather offsets from BedrockTools v1.5.18 offsets/World.hpp.
#define RABBIT_WEATHER_OFFSETS_NEEDED 1
#include "replay_weather_offsets.inc"

namespace rabbit {

uint32_t crc32(const uint8_t* data, size_t size) {
    return crcFinish(crcUpdate(crcStart(), data, size));
}

struct ReplayCore::Impl {
    std::recursive_mutex mutex;
    bool initialized = false;
    bool hooksInstalled = false;
    bool playbackHooksReady = false;
    bool recordingHooksReady = false;
    std::string version;
    std::string message = "Native ReplayCore is not initialized yet.";
    std::string state = "UNAVAILABLE";
    std::string signatureNote;
    std::string recordingPath;
    std::string playbackPath;
    bool inWorld = false;
    bool force = false;

    // Resolved native entry points.
    uintptr_t addrClientUpdate = 0;
    uintptr_t addrGetLocalPlayer = 0;
    uintptr_t addrTime = 0;
    uintptr_t addrSetTime = 0;
    uintptr_t addrFetchNearby = 0;
    uintptr_t addrBlockSourceGetBlock = 0;
    uintptr_t addrBlockSourceDimension = 0;
    uintptr_t addrTurnDelta = 0;
    uintptr_t addrStartDestroyGame = 0;
    uintptr_t addrStopDestroyGame = 0;
    uintptr_t addrStartBuildGame = 0;
    uintptr_t addrStartDestroySurvival = 0;
    uintptr_t addrStartBuildSurvival = 0;

    // Hook handles and trampolines. Optional hooks keep the raw entry point as fallback when
    // GlossHook reports failure, and only count as installed when GlossHook returned a handle.
    std::vector<GHook> hookHandles;
    bool timeHookInstalled = false;
    bool turnDeltaHookInstalled = false;
    bool blockHooksInstalled = false;
    bool (*clientUpdateOrig)(void*, bool, bool) = nullptr;
    void* (*getLocalPlayerOrig)(void*) = nullptr;
    int (*timeOrig)(void*) = nullptr;
    void (*setTimeFn)(void*, int) = nullptr;
    void (*turnDeltaOrig)(void*, void*) = nullptr;
    bool (*startDestroyGameOrig)(void*, const void*, uint8_t, bool*) = nullptr;
    bool (*startDestroySurvivalOrig)(void*, const void*, uint8_t, bool*) = nullptr;
    void (*stopDestroyGameOrig)(void*, const void*) = nullptr;
    void (*startBuildGameOrig)(void*, const void*, uint8_t, uint32_t) = nullptr;
    void (*startBuildSurvivalOrig)(void*, const void*, uint8_t, uint32_t) = nullptr;
    struct NativeActorEntry { void* actor; float distanceSquared; };
    struct NativeActorVector { NativeActorEntry* begin; NativeActorEntry* end; NativeActorEntry* capacityEnd; };
    static_assert(sizeof(NativeActorEntry) == 0x10, "DistanceSortedActor ABI must match BedrockTools");
    static_assert(sizeof(NativeActorVector) == 0x18, "NativeVector ABI must match BedrockTools");
    NativeActorVector (*fetchNearbyOrig)(void*, const Vec3Raw&, int) = nullptr;
    void onClientUpdateHook(void* client);
    void* (*releaseNativeBuffer)(void*) = nullptr;
    void* (*blockSourceGetBlockOrig)(void*, const void*) = nullptr;

    // Recording.
    bool armed = false;
    bool recording = false;
    std::string recordingHeader;
    RbrWriter writer;
    int64_t recordStartUs = 0;
    int64_t lastTimestampHint = 0;
    int64_t lastPoseUs = -1000000;
    int64_t lastWorldUs = -1000000;
    int64_t lastEntityUs = -1000000;
    int recordedEvents = 0;
    std::set<uint64_t> knownActors;
    std::chrono::steady_clock::time_point recordClock{};

    // Playback.
    bool playbackLoaded = false;
    PlaybackData playback;
    bool playing = false;
    bool paused = false;
    float speed = 1.0f;
    int64_t playbackPositionUs = 0;
    int64_t playStartUs = 0;
    std::chrono::steady_clock::time_point playClock{};
    int playbackTimeTicks = 0;
    double playbackRain = 0;
    double playbackLightning = 0;
    int64_t lastPlaybackWriteUs = 0;
    int lastAppliedTimeTicks = -1;

    uintptr_t clientInstance = 0;
    uintptr_t localPlayer = 0;

    static int64_t nowUs() {
        return std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count();
    }

    int64_t elapsedRecordUs() const {
        return std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now() - recordClock).count();
    }

    uintptr_t playerPtr() const {
        return localPlayer;
    }

    void resetRuntimeMessage(const std::string& newState, const std::string& newMessage) {
        state = newState;
        message = newMessage;
    }

    void removeHooks() {
        for (GHook handle : hookHandles) {
            if (handle) GlossHookDelete(handle);
        }
        hookHandles.clear();
        hooksInstalled = false;
        playbackHooksReady = false;
        recordingHooksReady = false;
        timeHookInstalled = false;
        turnDeltaHookInstalled = false;
        blockHooksInstalled = false;
        clientUpdateOrig = nullptr;
        timeOrig = reinterpret_cast<decltype(timeOrig)>(addrTime);
        turnDeltaOrig = reinterpret_cast<decltype(turnDeltaOrig)>(addrTurnDelta);
        startDestroyGameOrig = reinterpret_cast<decltype(startDestroyGameOrig)>(addrStartDestroyGame);
        startDestroySurvivalOrig = reinterpret_cast<decltype(startDestroySurvivalOrig)>(addrStartDestroySurvival);
        stopDestroyGameOrig = reinterpret_cast<decltype(stopDestroyGameOrig)>(addrStopDestroyGame);
        startBuildGameOrig = reinterpret_cast<decltype(startBuildGameOrig)>(addrStartBuildGame);
        startBuildSurvivalOrig = reinterpret_cast<decltype(startBuildSurvivalOrig)>(addrStartBuildSurvival);
    }

    bool readBlockAt(uintptr_t player, int x, int y, int z, std::string& out) {
        if (!blockSourceGetBlockOrig || !player) return false;
        if (!addressInExecutableMinecraft(addrBlockSourceGetBlock)) return false;
        uintptr_t dimension = 0;
        if (!readMemory(player + kOffActorDimension, dimension) || !dimension) return false;
        uintptr_t blockSource = 0;
        if (!readMemory(dimension + kOffDimensionBlockSource, blockSource) || !blockSource) return false;
        BlockPosRaw pos{x, y, z};
        void* block = blockSourceGetBlockOrig(reinterpret_cast<void*>(blockSource), &pos);
        if (!block) return false;
        const uintptr_t blockType = reinterpret_cast<uintptr_t>(block) + kOffBlockType;
        uintptr_t typePtr = 0;
        if (!readMemory(blockType, typePtr) || !typePtr) return false;
        const uintptr_t nameInfo = typePtr + kOffBlockTypeNameInfo + kOffNameInfoFullName;
        uint32_t kind = 0;
        if (!readMemory(nameInfo + kOffHashedStringKind, kind)) return false;
        if (kind == 1) {
            struct { const char* data; size_t size; } view{};
            if (!readMemory(nameInfo + kOffHashedStringData, view) || !view.data || view.size > 256) return false;
            out.assign(view.data, view.size);
            return !out.empty();
        }
        if (kind == 0) {
            // HashedString stores a libc++ std::string here. Copy the real object so short and
            // long strings both decode safely (BedrockTools Block::fullName uses the same ABI).
            if (nameInfo < 0x10000 || nameInfo > 0x00007FFFFFFFFFFFULL) return false;
            const auto* value = reinterpret_cast<const std::string*>(
                reinterpret_cast<const void*>(nameInfo + kOffHashedStringData));
            out = *value;
            return !out.empty() && out.size() <= 256;
        }
        return false;
    }

    bool readPlayerPose(uintptr_t player, Vec3Raw& pos, Vec2Raw& rot, int& dimension) {
        if (!player) return false;
        uintptr_t sv = 0;
        uintptr_t rv = 0;
        if (!readMemory(player + kOffActorStateVector, sv) || !sv) return false;
        if (!readMemory(player + kOffActorRotation, rv) || !rv) return false;
        if (!readMemory(sv, pos) || !readMemory(rv, rot)) return false;
        if (!std::isfinite(pos.x) || !std::isfinite(pos.y) || !std::isfinite(pos.z) ||
            !std::isfinite(rot.x) || !std::isfinite(rot.y)) return false;
        dimension = 0;
        uintptr_t dim = 0;
        if (readMemory(player + kOffActorDimension, dim) && dim && addrBlockSourceDimension) {
            uintptr_t bs = 0;
            if (readMemory(dim + kOffDimensionBlockSource, bs) && bs) {
                using DimFn = int (*)(void*);
                auto fn = reinterpret_cast<DimFn>(addrBlockSourceDimension);
                dimension = fn(reinterpret_cast<void*>(bs));
            }
        }
        return true;
    }

    void writePose(uintptr_t player, const PlayerSample& sample) {
        if (!player) return;
        uintptr_t sv = 0;
        uintptr_t rv = 0;
        if (!readMemory(player + kOffActorStateVector, sv) || !sv) return;
        if (!readMemory(player + kOffActorRotation, rv) || !rv) return;
        Vec3Raw pos{sample.x, sample.y, sample.z};
        Vec2Raw rot{sample.yaw, sample.pitch};
        writeMemory(sv, pos);
        writeMemory(rv, rot);
    }

    void applyWeather(uintptr_t player, const WorldSample* sample) {
        if (!player || !sample) return;
        uintptr_t dimension = 0;
        uintptr_t weather = 0;
        if (!readMemory(player + kOffActorDimension, dimension) || !dimension) return;
        if (!readMemory(dimension + kOffDimensionWeather, weather) || !weather) return;
        const float rain = static_cast<float>(std::clamp(sample->rainLevel, 0.0f, 1.0f));
        const float lightning = static_cast<float>(std::clamp(sample->lightningLevel, 0.0f, 1.0f));
        writeMemory(weather + kOffWeatherOldRain, rain);
        writeMemory(weather + kOffWeatherRain, rain);
        writeMemory(weather + kOffWeatherTargetRain, rain);
        writeMemory(weather + kOffWeatherOldLightning, lightning);
        writeMemory(weather + kOffWeatherLightning, lightning);
        writeMemory(weather + kOffWeatherTargetLightning, lightning);
    }

    void recordPose(uintptr_t player) {
        if (!writer.isOpen() || !player) return;
        Vec3Raw pos{};
        Vec2Raw rot{};
        int dimension = 0;
        if (!readPlayerPose(player, pos, rot, dimension)) return;
        const int64_t elapsed = elapsedRecordUs();
        if (elapsed - lastPoseUs < kRecordIntervalUs) return;
        lastPoseUs = elapsed;
        std::string payload = "{\"x\":" + formatFloat(pos.x) + ",\"y\":" + formatFloat(pos.y) +
            ",\"z\":" + formatFloat(pos.z) + ",\"yaw\":" + formatFloat(rot.x) +
            ",\"pitch\":" + formatFloat(rot.y) + ",\"dimension\":" + std::to_string(dimension) + "}";
        if (writer.append(elapsed, 2, payload)) recordedEvents++;
        if (writer.append(elapsed, 9, payload)) recordedEvents++;
    }

    void recordWorld(uintptr_t player) {
        if (!writer.isOpen() || !player) return;
        const int64_t elapsed = elapsedRecordUs();
        if (elapsed - lastWorldUs < kWorldIntervalUs) return;
        lastWorldUs = elapsed;
        int timeOfDay = 0;
        uintptr_t level = 0;
        if (timeOrig && readMemory(player + kOffActorLevel, level) && level) {
            const int ticks = timeOrig(reinterpret_cast<void*>(level));
            timeOfDay = ((ticks % 24000) + 24000) % 24000;
        }
        float rain = 0;
        float lightning = 0;
        int dimension = 0;
        uintptr_t dim = 0;
        if (readMemory(player + kOffActorDimension, dim) && dim) {
            if (addrBlockSourceDimension) {
                uintptr_t bs = 0;
                if (readMemory(dim + kOffDimensionBlockSource, bs) && bs) {
                    using DimFn = int (*)(void*);
                    dimension = reinterpret_cast<DimFn>(addrBlockSourceDimension)(reinterpret_cast<void*>(bs));
                }
            }
            uintptr_t weather = 0;
            if (readMemory(dim + kOffDimensionWeather, weather) && weather) {
                readMemory(weather + kOffWeatherRain, rain);
                readMemory(weather + kOffWeatherLightning, lightning);
            }
        }
        const char* weatherName = lightning > 0.2f ? "thunder" : (rain > 0.2f ? "rain" : "clear");
        std::string payload = "{\"timeOfDay\":" + std::to_string(timeOfDay) +
            ",\"weather\":\"" + weatherName + "\",\"rainLevel\":" + formatFloat(rain) +
            ",\"lightningLevel\":" + formatFloat(lightning) +
            ",\"dimension\":" + std::to_string(dimension) + "}";
        if (writer.append(elapsed, 7, payload)) recordedEvents++;
    }

    void recordEntities(uintptr_t player) {
        if (!writer.isOpen() || !player || !fetchNearbyOrig || !releaseNativeBuffer) return;
        const int64_t elapsed = elapsedRecordUs();
        if (elapsed - lastEntityUs < kEntityIntervalUs) return;
        lastEntityUs = elapsed;
        // The C++ ABI passes the 24-byte NativeVector through a hidden buffer. This matches
        // BedrockTools sdk/world/NearbyActors.hpp (DistanceSortedActor is 0x10 bytes).
        constexpr size_t kMaxActors = 128;
        const Vec3Raw extent{32.0f, 32.0f, 32.0f};
        NativeActorVector result = fetchNearbyOrig(reinterpret_cast<void*>(player), extent, 0x100);
        const uintptr_t begin = reinterpret_cast<uintptr_t>(result.begin);
        const uintptr_t end = reinterpret_cast<uintptr_t>(result.end);
        const uintptr_t capacity = reinterpret_cast<uintptr_t>(result.capacityEnd);
        const bool vectorValid = begin != 0 && end >= begin && capacity >= end &&
            ((end - begin) % sizeof(NativeActorEntry)) == 0;
        const size_t total = vectorValid ? static_cast<size_t>((end - begin) / sizeof(NativeActorEntry)) : 0;
        std::set<uint64_t> seen;
        if (vectorValid && total <= 256) {
            size_t count = 0;
            for (size_t i = 0; i < total && count < kMaxActors; ++i) {
                void* actor = result.begin[i].actor;
                if (!actor || reinterpret_cast<uintptr_t>(actor) == player) continue;
                const uintptr_t address = reinterpret_cast<uintptr_t>(actor);
                const uint64_t id = static_cast<uint64_t>(address);
                seen.insert(id);
                Vec3Raw pos{};
                Vec2Raw rot{};
                uintptr_t sv = 0;
                uintptr_t rv = 0;
                if (!readMemory(address + kOffActorStateVector, sv) || !sv) continue;
                if (!readMemory(address + kOffActorRotation, rv) || !rv) continue;
                if (!readMemory(sv, pos) || !readMemory(rv, rot)) continue;
                if (!std::isfinite(pos.x) || !std::isfinite(pos.y) || !std::isfinite(pos.z) ||
                    !std::isfinite(rot.x) || !std::isfinite(rot.y)) continue;
                uint32_t categories = 0;
                int hurt = 0;
                readMemory(address + kOffActorCategories, categories);
                readMemory(address + kOffActorHurtTime, hurt);
                char idBuffer[32];
                std::snprintf(idBuffer, sizeof(idBuffer), "e%llx", static_cast<unsigned long long>(id & 0xFFFFFFFFFFFFULL));
                if (!knownActors.count(id)) {
                    knownActors.insert(id);
                    char typeBuffer[32];
                    std::snprintf(typeBuffer, sizeof(typeBuffer), "actor:0x%x", categories);
                    std::string spawn = std::string("{\"id\":\"") + idBuffer +
                        "\",\"type\":\"" + typeBuffer + "\"}";
                    if (writer.append(elapsed, 3, spawn)) recordedEvents++;
                }
                std::string payload = std::string("{\"id\":\"") + idBuffer + "\",\"x\":" +
                    formatFloat(pos.x) + ",\"y\":" + formatFloat(pos.y) + ",\"z\":" +
                    formatFloat(pos.z) + ",\"yaw\":" + formatFloat(rot.x) + ",\"pitch\":" +
                    formatFloat(rot.y) + ",\"categories\":" + std::to_string(categories) +
                    ",\"hurtTime\":" + std::to_string(hurt) + "}";
                if (writer.append(elapsed, 5, payload)) recordedEvents++;
                count++;
            }
        }
        if (begin) releaseNativeBuffer(result.begin);
        // If the result was truncated at kMaxActors, unseen actors were not necessarily gone.
        if (!vectorValid || total > kMaxActors) return;
        std::vector<uint64_t> gone;
        for (uint64_t id : knownActors) {
            if (!seen.count(id)) gone.push_back(id);
        }
        for (uint64_t id : gone) {
            knownActors.erase(id);
            char idBuffer[32];
            std::snprintf(idBuffer, sizeof(idBuffer), "e%llx", static_cast<unsigned long long>(id & 0xFFFFFFFFFFFFULL));
            if (writer.append(elapsed, 4, std::string("{\"id\":\"") + idBuffer + "\"}")) recordedEvents++;
        }
    }

    void appendBlockEvent(int64_t elapsed, const int32_t xyz[3], const char* action, const std::string& block) {
        if (!recording || !writer.isOpen()) return;
        const int64_t safeElapsed = std::max<int64_t>(elapsed, lastTimestampHint);
        std::string payload = std::string("{\"action\":\"") + action + "\",\"x\":" + std::to_string(xyz[0]) +
            ",\"y\":" + std::to_string(xyz[1]) + ",\"z\":" + std::to_string(xyz[2]) +
            ",\"block\":\"" + escapeJson(block) + "\",\"source\":\"native_game_mode_hook\"}";
        if (writer.append(safeElapsed, 6, payload)) {
            recordedEvents++;
            lastTimestampHint = safeElapsed;
        }
    }

    void recordBlock(const void* position, const char* action) {
        if (!recording || !writer.isOpen() || !position) return;
        int32_t xyz[3]{};
        if (!readRaw(position, xyz, sizeof(xyz))) return;
        std::string block;
        if (!readBlockAt(localPlayer, xyz[0], xyz[1], xyz[2], block)) block = "minecraft:unknown";
        appendBlockEvent(std::max<int64_t>(elapsedRecordUs(), 0), xyz, action, block);
    }

    void finalizeRecording(bool keepFile);
    bool startRecordingLocked(const std::string& path, const std::string& headerJson);
    void startPlaybackLocked(uintptr_t player);
    int64_t currentPlaybackUs() const {
        if (!playing) return playbackPositionUs;
        const int64_t delta = std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now() - playClock).count();
        const int64_t scaled = static_cast<int64_t>(static_cast<double>(delta) * speed);
        return std::clamp<int64_t>(playStartUs + scaled, 0, playback.durationUs);
    }
    void applyPlaybackLocked(uintptr_t player, int64_t positionUs);
    std::string statusLocked();
};

// Weather offsets included from a tiny generated header to keep the values in one
// place with the attribution note.
void ReplayCore::Impl::finalizeRecording(bool keepFile) {
    if (!recording && !writer.isOpen()) {
        armed = false;
        if (state == "RECORDING" || state == "ARMED") resetRuntimeMessage("IDLE", "No recording is active.");
        return;
    }
    const bool ok = keepFile ? writer.finish() : (writer.abort(), false);
    const int events = recordedEvents;
    RLOG(INFO, "finalizeRecording keep=%d ok=%d events=%d path=%s", keepFile ? 1 : 0, ok ? 1 : 0,
         events, recordingPath.c_str());
    recording = false;
    armed = false;
    knownActors.clear();
    lastTimestampHint = 0;
    lastPoseUs = lastWorldUs = lastEntityUs = -1000000;
    if (ok) {
        resetRuntimeMessage("IDLE", "Recording saved: " + recordingPath + " (" + std::to_string(events) + " events)");
    } else {
        resetRuntimeMessage("ERROR", keepFile ? ("Could not finalize recording: " + recordingPath)
                                              : "Recording cancelled.");
    }
    recordedEvents = 0;
    inWorld = localPlayer != 0;
}

bool ReplayCore::Impl::startRecordingLocked(const std::string& path, const std::string& headerJson) {
    if (!recordingHooksReady || !hooksInstalled) {
        resetRuntimeMessage("UNAVAILABLE", message);
        return false;
    }
    if (recording) {
        message = "A recording is already active.";
        return false;
    }
    if (playbackLoaded) {
        resetRuntimeMessage("ERROR", "Stop replay playback before starting a recording.");
        return false;
    }
    if (path.size() < 4 || path.compare(path.size() - 4, 4, ".rbr") != 0) {
        resetRuntimeMessage("ERROR", "Recording path must end with .rbr");
        return false;
    }
    if (!writer.open(path, headerJson)) {
        resetRuntimeMessage("ERROR", "Could not create the replay file: " + path);
        return false;
    }
    recordingPath = path;
    recordingHeader = headerJson;
    recording = true;
    armed = true;
    recordedEvents = 0;
    knownActors.clear();
    lastTimestampHint = 0;
    lastPoseUs = lastWorldUs = lastEntityUs = -1000000;
    recordClock = std::chrono::steady_clock::now();
    RLOG(INFO, "startRecording path=%s headerBytes=%zu", path.c_str(), headerJson.size());
    resetRuntimeMessage("RECORDING", "Recording to " + path + ". Leave the world or press Stop to finalize.");
    return true;
}

void ReplayCore::Impl::startPlaybackLocked(uintptr_t player) {
    if (!playbackLoaded) return;
    if (player == 0) return;
    const int64_t startUs = std::clamp<int64_t>(playbackPositionUs, 0, playback.durationUs);
    playing = true;
    paused = false;
    playbackPositionUs = startUs;
    playStartUs = startUs;
    playClock = std::chrono::steady_clock::now();
    lastAppliedTimeTicks = -1;
    RLOG(INFO, "startPlayback positionMs=%lld durationMs=%lld speed=%.2f", static_cast<long long>(startUs / 1000),
         static_cast<long long>(playback.durationUs / 1000), static_cast<double>(speed));
    resetRuntimeMessage("PLAYING", "Playing native replay in the temporary replay world.");
    applyPlaybackLocked(player, startUs);
}

void ReplayCore::Impl::applyPlaybackLocked(uintptr_t player, int64_t positionUs) {
    PlayerSample poseSample{};
    const PlayerSample* pose = findPlayerSample(playback, positionUs, poseSample);
    if (pose) writePose(player, *pose);
    WorldSample world{};
    if (!findWorldSample(playback, positionUs, world)) return;
    const int ticks = ((world.timeOfDay % 24000) + 24000) % 24000;
    playbackTimeTicks = ticks;
    playbackRain = world.rainLevel;
    playbackLightning = world.lightningLevel;
    applyWeather(player, &world);
    if (setTimeFn && ticks != lastAppliedTimeTicks) {
        uintptr_t level = 0;
        if (readMemory(player + kOffActorLevel, level) && level) {
            setTimeFn(reinterpret_cast<void*>(level), ticks);
            lastAppliedTimeTicks = ticks;
        }
    }
}

std::string ReplayCore::Impl::statusLocked() {
    auto line = [&](const std::string& key, const std::string& value) {
        std::string clean = value;
        for (char& c : clean) {
            if (c == '\n' || c == '\r') c = ' ';
        }
        return key + "=" + clean + "\n";
    };
    std::string out;
    out += line("state", state);
    out += line("message", message);
    out += line("hooks", hooksInstalled ? "1" : "0");
    out += line("playbackHooks", playbackHooksReady ? "1" : "0");
    out += line("recordingHooks", recordingHooksReady ? "1" : "0");
    out += line("timeHook", timeHookInstalled ? "1" : "0");
    out += line("turnDeltaHook", turnDeltaHookInstalled ? "1" : "0");
    out += line("blockHooks", blockHooksInstalled ? "1" : "0");
    out += line("setTime", setTimeFn ? "1" : "0");
    out += line("hookHandles", std::to_string(hookHandles.size()));
    out += line("inWorld", inWorld ? "1" : "0");
    out += line("events", std::to_string(recording ? recordedEvents : writer.events()));
    out += line("positionMs", std::to_string(currentPlaybackUs() / 1000));
    out += line("durationMs", std::to_string(playback.durationUs / 1000));
    out += line("speed", formatFloat(speed));
    out += line("version", version);
    out += line("signatures", signatureNote);
    out += line("recordingPath", recordingPath);
    out += line("playbackPath", playbackPath);
    return out;
}

// ---------------------------------------------------------------------------
// Hook detours
// ---------------------------------------------------------------------------

namespace {
ReplayCore::Impl* g_impl = nullptr;

void addFaceOffset(const int32_t clicked[3], uint8_t face, int32_t out[3]) {
    out[0] = clicked[0];
    out[1] = clicked[1];
    out[2] = clicked[2];
    switch (face) {
        case 0: out[1] -= 1; break; // down
        case 1: out[1] += 1; break; // up
        case 2: out[2] -= 1; break; // north
        case 3: out[2] += 1; break; // south
        case 4: out[0] -= 1; break; // west
        case 5: out[0] += 1; break; // east
        default: break;
    }
}

bool clientUpdateDetour(void* client, bool first, bool second) {
    auto* impl = g_impl;
    bool result = false;
    if (impl && impl->clientUpdateOrig) result = impl->clientUpdateOrig(client, first, second);
    if (impl) {
        std::lock_guard<std::recursive_mutex> lock(impl->mutex);
        impl->onClientUpdateHook(client);
    }
    return result;
}

void turnDeltaDetour(void* player, void* delta) {
    auto* impl = g_impl;
    bool suppress = false;
    if (impl) {
        std::lock_guard<std::recursive_mutex> lock(impl->mutex);
        suppress = delta && impl->playbackLoaded && (impl->playing || impl->paused);
    }
    if (suppress) std::memset(delta, 0, sizeof(Vec2Raw));
    if (impl && impl->turnDeltaOrig) impl->turnDeltaOrig(player, delta);
}

int timeDetour(void* level) {
    auto* impl = g_impl;
    if (!impl) return 0;
    int forced = 0;
    bool overrideTime = false;
    {
        std::lock_guard<std::recursive_mutex> lock(impl->mutex);
        overrideTime = impl->playbackLoaded && (impl->playing || impl->paused);
        forced = impl->playbackTimeTicks;
    }
    if (overrideTime) return forced;
    if (impl->timeOrig) return impl->timeOrig(level);
    return 0;
}

bool startDestroyDetour(void* gameMode, const void* position, uint8_t face, bool* destroyed,
                        bool (*original)(void*, const void*, uint8_t, bool*)) {
    auto* impl = g_impl;
    int32_t xyz[3]{};
    bool hasPos = position && readRaw(position, xyz, sizeof(xyz));
    std::string before;
    bool hadBefore = false;
    if (impl && hasPos) {
        std::lock_guard<std::recursive_mutex> lock(impl->mutex);
        hadBefore = impl->recording && impl->readBlockAt(impl->localPlayer, xyz[0], xyz[1], xyz[2], before);
    }
    const bool result = original ? original(gameMode, position, face, destroyed) : false;
    if (impl && hasPos && hadBefore) {
        std::lock_guard<std::recursive_mutex> lock(impl->mutex);
        std::string after;
        const bool hadAfter = impl->recording && impl->readBlockAt(impl->localPlayer, xyz[0], xyz[1], xyz[2], after);
        if (impl->recording && (!hadAfter || before != after) && before != "minecraft:air") {
            impl->appendBlockEvent(std::max<int64_t>(impl->elapsedRecordUs(), 0), xyz, "break", before);
        }
    } else if (impl && hasPos && !hadBefore && result && destroyed && *destroyed) {
        std::lock_guard<std::recursive_mutex> lock(impl->mutex);
        impl->appendBlockEvent(std::max<int64_t>(impl->elapsedRecordUs(), 0), xyz, "break", "minecraft:unknown");
    }
    return result;
}
bool startDestroyGameDetour(void* gameMode, const void* position, uint8_t face, bool* destroyed) {
    return startDestroyDetour(gameMode, position, face, destroyed, g_impl ? g_impl->startDestroyGameOrig : nullptr);
}
bool startDestroySurvivalDetour(void* gameMode, const void* position, uint8_t face, bool* destroyed) {
    return startDestroyDetour(gameMode, position, face, destroyed, g_impl ? g_impl->startDestroySurvivalOrig : nullptr);
}
void stopDestroyDetour(void* gameMode, const void* position,
                       void (*original)(void*, const void*)) {
    auto* impl = g_impl;
    int32_t xyz[3]{};
    bool hasPos = position && readRaw(position, xyz, sizeof(xyz));
    std::string before;
    bool hadBefore = false;
    if (impl && hasPos) {
        std::lock_guard<std::recursive_mutex> lock(impl->mutex);
        hadBefore = impl->recording && impl->readBlockAt(impl->localPlayer, xyz[0], xyz[1], xyz[2], before);
    }
    if (original) original(gameMode, position);
    if (impl && hasPos && hadBefore) {
        std::lock_guard<std::recursive_mutex> lock(impl->mutex);
        std::string after;
        const bool hadAfter = impl->recording && impl->readBlockAt(impl->localPlayer, xyz[0], xyz[1], xyz[2], after);
        if (impl->recording && (!hadAfter || before != after) && before != "minecraft:air") {
            impl->appendBlockEvent(std::max<int64_t>(impl->elapsedRecordUs(), 0), xyz, "break", before);
        }
    }
}
void stopDestroyGameDetour(void* gameMode, const void* position) {
    stopDestroyDetour(gameMode, position, g_impl ? g_impl->stopDestroyGameOrig : nullptr);
}
void startBuildDetour(void* gameMode, const void* position, uint8_t face, uint32_t mode,
                      void (*original)(void*, const void*, uint8_t, uint32_t)) {
    auto* impl = g_impl;
    int32_t clicked[3]{};
    int32_t target[3]{};
    bool hasPos = position && readRaw(position, clicked, sizeof(clicked));
    if (hasPos) addFaceOffset(clicked, face, target);
    std::string beforeTarget;
    std::string beforeClicked;
    bool hadBeforeTarget = false;
    bool hadBeforeClicked = false;
    if (impl && hasPos) {
        std::lock_guard<std::recursive_mutex> lock(impl->mutex);
        hadBeforeTarget = impl->recording && impl->readBlockAt(impl->localPlayer, target[0], target[1], target[2], beforeTarget);
        hadBeforeClicked = impl->recording && impl->readBlockAt(impl->localPlayer, clicked[0], clicked[1], clicked[2], beforeClicked);
    }
    if (original) original(gameMode, position, face, mode);
    if (impl && hasPos) {
        std::lock_guard<std::recursive_mutex> lock(impl->mutex);
        if (!impl->recording) return;
        std::string afterTarget;
        std::string afterClicked;
        const bool hadAfterTarget = hadBeforeTarget &&
            impl->readBlockAt(impl->localPlayer, target[0], target[1], target[2], afterTarget);
        const bool hadAfterClicked = hadBeforeClicked &&
            impl->readBlockAt(impl->localPlayer, clicked[0], clicked[1], clicked[2], afterClicked);
        if (hadBeforeTarget && (!hadAfterTarget || beforeTarget != afterTarget) && afterTarget != "minecraft:air") {
            impl->appendBlockEvent(std::max<int64_t>(impl->elapsedRecordUs(), 0), target, "place",
                hadAfterTarget ? afterTarget : beforeTarget);
        } else if (hadBeforeClicked && hadAfterClicked && beforeClicked != afterClicked &&
                   afterClicked != "minecraft:air") {
            impl->appendBlockEvent(std::max<int64_t>(impl->elapsedRecordUs(), 0), clicked, "place", afterClicked);
        }
    }
}
void startBuildGameDetour(void* gameMode, const void* position, uint8_t face, uint32_t mode) {
    startBuildDetour(gameMode, position, face, mode, g_impl ? g_impl->startBuildGameOrig : nullptr);
}
void startBuildSurvivalDetour(void* gameMode, const void* position, uint8_t face, uint32_t mode) {
    startBuildDetour(gameMode, position, face, mode, g_impl ? g_impl->startBuildSurvivalOrig : nullptr);
}
} // namespace

// Add hook processing method through a small extension of Impl.
} // namespace rabbit

// The Impl is declared with a member function that is defined here to keep the
// hook detours and the core state in one translation unit.
namespace rabbit {
void ReplayCore::Impl::onClientUpdateHook(void* client) {
    clientInstance = reinterpret_cast<uintptr_t>(client);
    uintptr_t player = 0;
    if (client && getLocalPlayerOrig) {
        player = reinterpret_cast<uintptr_t>(getLocalPlayerOrig(client));
        if (player && !inWorld && recording) {
            // Player became available again while recording; keep going.
        }
    }
    localPlayer = player;
    inWorld = player != 0;

    if (playbackLoaded) {
        if (!player) {
            if (playing || paused) {
                playing = false;
                paused = false;
                resetRuntimeMessage("IDLE", "Replay playback stopped because the world closed.");
                playbackLoaded = false;
            }
            return;
        }
        if (!playing && !paused) {
            startPlaybackLocked(player);
            return;
        }
        const int64_t positionUs = currentPlaybackUs();
        if (playing && positionUs >= playback.durationUs) {
            playbackPositionUs = playback.durationUs;
            playing = false;
            paused = true;
            resetRuntimeMessage("PAUSED", "Replay reached the end. Press Stop or leave the replay world.");
        }
        applyPlaybackLocked(player, playing || paused ? (playing ? positionUs : playbackPositionUs) : positionUs);
        if (playing || paused) playbackPositionUs = positionUs;
        return;
    }

    if (recording) {
        if (!player) {
            finalizeRecording(true);
            return;
        }
        recordPose(player);
        recordWorld(player);
        recordEntities(player);
        return;
    }

    if (armed && player && !recording) {
        // Recording was armed before entering a world. Start as soon as the player exists.
        if (!startRecordingLocked(recordingPath, recordingHeader)) {
            armed = false;
        } else {
            recordPose(player);
            recordWorld(player);
        }
    }
}
} // namespace rabbit

// ---------------------------------------------------------------------------
// Signature resolution, hook installation, and public API
// ---------------------------------------------------------------------------

namespace {
void* linkGlossHook(uintptr_t address, void* detour, void** original) {
    if (!address || !detour || !original) return nullptr;
    static std::once_flag initOnce;
    std::call_once(initOnce, [] { GlossInit(true); });
    return GlossHook(reinterpret_cast<void*>(address), detour, original);
}
} // namespace

namespace rabbit {

ReplayCore::ReplayCore() : impl_(new Impl()) { g_impl = impl_; }
ReplayCore& ReplayCore::instance() {
    static ReplayCore core;
    return core;
}

std::string ReplayCore::initialize(const std::string& minecraftVersion, bool force) {
    std::lock_guard<std::recursive_mutex> lock(impl_->mutex);
    // Never let an unknown/blank version wipe an active native session (for example a UI panel
    // opened while VersionManager is not ready).
    if (impl_->initialized && minecraftVersion.empty()) return impl_->statusLocked();
    // Keep the active hooks for this game session. A failed attempt (hooks not installed) retries
    // automatically once libminecraftpe.so is loaded.
    if (impl_->initialized && !force && impl_->hooksInstalled) return impl_->statusLocked();
    if (impl_->initialized && force && (impl_->recording || impl_->playbackLoaded)) {
        impl_->resetRuntimeMessage(impl_->state, "Stop recording or playback before reinitializing native hooks.");
        return impl_->statusLocked();
    }
    if (impl_->initialized && force) impl_->removeHooks();
    impl_->removeHooks();
    impl_->version = minecraftVersion;
    impl_->initialized = true;
    impl_->message = "Native ReplayCore needs Minecraft Bedrock 1.26.71 ARM64 signature rules.";
    impl_->signatureNote.clear();
    impl_->resetRuntimeMessage("UNAVAILABLE", impl_->message);
    if (minecraftVersion.rfind(kTargetMinecraftVersion, 0) != 0) {
        impl_->message = "Native ReplayCore has signature rules only for Minecraft " +
            std::string(kTargetMinecraftVersion) + " (installed: " +
            (minecraftVersion.empty() ? "unknown" : minecraftVersion) +
            "). It does not guess addresses for other versions. The Script API pack remains optional.";
        impl_->resetRuntimeMessage("UNAVAILABLE", impl_->message);
        return impl_->statusLocked();
    }
    const ResolvedSignatures resolved = resolveSignatures();
    impl_->signatureNote = "rules=BedrockTools-v1.5.18;module=libminecraftpe.so;matched=" + std::to_string(resolved.addresses.size()) +
        ";missingRequired=" + (resolved.missingRequired.empty() ? "none" : resolved.missingRequired) +
        ";missingOptional=" + (resolved.missingOptional.empty() ? "none" : resolved.missingOptional) +
        ";duplicate=" + (resolved.duplicate.empty() ? "none" : resolved.duplicate);
    RLOG(INFO, "initialize version=%s target=%s signatures=%s", minecraftVersion.c_str(),
         kTargetMinecraftVersion, impl_->signatureNote.c_str());
    if (!resolved.missingRequired.empty()) {
        impl_->message = "Native ReplayCore could not verify the required Minecraft " +
            std::string(kTargetMinecraftVersion) + " signatures on this build: " +
            resolved.missingRequired + ". Hooks were not installed.";
        impl_->resetRuntimeMessage("UNAVAILABLE", impl_->message);
        return impl_->statusLocked();
    }
    auto address = [&](const char* name) -> uintptr_t {
        auto it = resolved.addresses.find(name);
        return it == resolved.addresses.end() ? 0 : it->second;
    };
    impl_->addrClientUpdate = address("ClientInstanceUpdate");
    impl_->addrGetLocalPlayer = address("ClientInstanceGetLocalPlayer");
    impl_->addrTime = address("Time");
    impl_->addrSetTime = address("SetTime");
    impl_->addrFetchNearby = address("ActorFetchNearbyActorsSorted");
    impl_->addrBlockSourceGetBlock = address("BlockSourceGetBlock");
    impl_->addrBlockSourceDimension = address("BlockSourceGetDimensionId");
    impl_->addrTurnDelta = address("LocalPlayerApplyTurnDelta");
    impl_->addrStartDestroyGame = address("GameModeStartDestroyBlock");
    impl_->addrStopDestroyGame = address("GameModeStopDestroyBlock");
    impl_->addrStartBuildGame = address("GameModeStartBuildBlock");
    impl_->addrStartDestroySurvival = address("SurvivalModeStartDestroyBlock");
    impl_->addrStartBuildSurvival = address("SurvivalModeStartBuildBlock");

    impl_->getLocalPlayerOrig = reinterpret_cast<decltype(impl_->getLocalPlayerOrig)>(impl_->addrGetLocalPlayer);
    impl_->timeOrig = reinterpret_cast<decltype(impl_->timeOrig)>(impl_->addrTime);
    impl_->setTimeFn = reinterpret_cast<decltype(impl_->setTimeFn)>(impl_->addrSetTime);
    impl_->fetchNearbyOrig = reinterpret_cast<decltype(impl_->fetchNearbyOrig)>(impl_->addrFetchNearby);
    impl_->turnDeltaOrig = reinterpret_cast<decltype(impl_->turnDeltaOrig)>(impl_->addrTurnDelta);
    impl_->startDestroyGameOrig = reinterpret_cast<decltype(impl_->startDestroyGameOrig)>(impl_->addrStartDestroyGame);
    impl_->startDestroySurvivalOrig = reinterpret_cast<decltype(impl_->startDestroySurvivalOrig)>(impl_->addrStartDestroySurvival);
    impl_->stopDestroyGameOrig = reinterpret_cast<decltype(impl_->stopDestroyGameOrig)>(impl_->addrStopDestroyGame);
    impl_->startBuildGameOrig = reinterpret_cast<decltype(impl_->startBuildGameOrig)>(impl_->addrStartBuildGame);
    impl_->startBuildSurvivalOrig = reinterpret_cast<decltype(impl_->startBuildSurvivalOrig)>(impl_->addrStartBuildSurvival);
    impl_->releaseNativeBuffer = nullptr;
    if (void* minecraft = dlopen("libminecraftpe.so", RTLD_NOW | RTLD_NOLOAD)) {
        impl_->releaseNativeBuffer = reinterpret_cast<decltype(impl_->releaseNativeBuffer)>(dlsym(minecraft, "_ZdlPv"));
        dlclose(minecraft);
    }
    if (!impl_->releaseNativeBuffer) {
        impl_->releaseNativeBuffer = reinterpret_cast<decltype(impl_->releaseNativeBuffer)>(dlsym(RTLD_DEFAULT, "_ZdlPv"));
    }
    impl_->blockSourceGetBlockOrig = reinterpret_cast<decltype(impl_->blockSourceGetBlockOrig)>(impl_->addrBlockSourceGetBlock);

    if (!addressInExecutableMinecraft(impl_->addrClientUpdate)) {
        impl_->message = "Resolved ClientInstanceUpdate is not in an executable segment of libminecraftpe.so. Hooks were not installed.";
        impl_->resetRuntimeMessage("UNAVAILABLE", impl_->message);
        return impl_->statusLocked();
    }
    void* clientTrampoline = nullptr;
    GHook clientHook = linkGlossHook(impl_->addrClientUpdate, reinterpret_cast<void*>(clientUpdateDetour), &clientTrampoline);
    if (!clientHook || !clientTrampoline) {
        impl_->message = "Native ReplayCore resolved signatures but could not install the ClientInstanceUpdate hook on this device.";
        impl_->resetRuntimeMessage("UNAVAILABLE", impl_->message);
        return impl_->statusLocked();
    }
    impl_->clientUpdateOrig = reinterpret_cast<decltype(impl_->clientUpdateOrig)>(clientTrampoline);
    impl_->hookHandles.push_back(clientHook);
    impl_->hooksInstalled = true;

    // Optional hooks: install only when the signature resolved uniquely AND GlossHook returned a
    // handle and trampoline. On failure keep the raw address for direct calls and do not route
    // through a detour whose trampoline is missing.
    auto installOptional = [&](uintptr_t addr, void* detour, void** origSlot, bool& flag) -> bool {
        if (!addr || !addressInExecutableMinecraft(addr)) return false;
        void* raw = *origSlot;
        void* trampoline = raw;
        GHook handle = linkGlossHook(addr, detour, &trampoline);
        if (!handle || !trampoline) return false;
        *origSlot = trampoline;
        impl_->hookHandles.push_back(handle);
        flag = true;
        return true;
    };
    installOptional(impl_->addrTime, reinterpret_cast<void*>(timeDetour),
                    reinterpret_cast<void**>(&impl_->timeOrig), impl_->timeHookInstalled);
    installOptional(impl_->addrTurnDelta, reinterpret_cast<void*>(turnDeltaDetour),
                    reinterpret_cast<void**>(&impl_->turnDeltaOrig), impl_->turnDeltaHookInstalled);
    bool destroyGame = false;
    bool destroySurvival = false;
    bool stopDestroy = false;
    bool buildGame = false;
    bool buildSurvival = false;
    installOptional(impl_->addrStartDestroyGame, reinterpret_cast<void*>(startDestroyGameDetour),
                    reinterpret_cast<void**>(&impl_->startDestroyGameOrig), destroyGame);
    installOptional(impl_->addrStartDestroySurvival, reinterpret_cast<void*>(startDestroySurvivalDetour),
                    reinterpret_cast<void**>(&impl_->startDestroySurvivalOrig), destroySurvival);
    installOptional(impl_->addrStopDestroyGame, reinterpret_cast<void*>(stopDestroyGameDetour),
                    reinterpret_cast<void**>(&impl_->stopDestroyGameOrig), stopDestroy);
    installOptional(impl_->addrStartBuildGame, reinterpret_cast<void*>(startBuildGameDetour),
                    reinterpret_cast<void**>(&impl_->startBuildGameOrig), buildGame);
    installOptional(impl_->addrStartBuildSurvival, reinterpret_cast<void*>(startBuildSurvivalDetour),
                    reinterpret_cast<void**>(&impl_->startBuildSurvivalOrig), buildSurvival);
    impl_->blockHooksInstalled = destroyGame || destroySurvival || stopDestroy || buildGame || buildSurvival;

    const bool directAddressesValid = impl_->addrGetLocalPlayer && addressInExecutableMinecraft(impl_->addrGetLocalPlayer) &&
        impl_->addrTime && addressInExecutableMinecraft(impl_->addrTime) &&
        impl_->addrFetchNearby && addressInExecutableMinecraft(impl_->addrFetchNearby) &&
        impl_->addrBlockSourceGetBlock && addressInExecutableMinecraft(impl_->addrBlockSourceGetBlock);
    if (!directAddressesValid) {
        impl_->message = "A required direct entry point is outside libminecraftpe.so. Hooks were removed.";
        impl_->removeHooks();
        impl_->resetRuntimeMessage("UNAVAILABLE", impl_->message);
        return impl_->statusLocked();
    }
    impl_->recordingHooksReady = impl_->addrGetLocalPlayer && impl_->addrTime && impl_->addrFetchNearby &&
        impl_->addrBlockSourceGetBlock && impl_->releaseNativeBuffer;
    impl_->playbackHooksReady = impl_->addrGetLocalPlayer && impl_->timeHookInstalled && impl_->turnDeltaHookInstalled;
    if (impl_->addrSetTime && !addressInExecutableMinecraft(impl_->addrSetTime)) impl_->setTimeFn = nullptr;
    RLOG(INFO, "hooks installed handles=%zu clientUpdate=1 timeHook=%d turnDeltaHook=%d blockHooks=%d "
         "recordingReady=%d playbackReady=%d setTime=%d releaseBuffer=%d",
         impl_->hookHandles.size(), impl_->timeHookInstalled ? 1 : 0, impl_->turnDeltaHookInstalled ? 1 : 0,
         impl_->blockHooksInstalled ? 1 : 0, impl_->recordingHooksReady ? 1 : 0,
         impl_->playbackHooksReady ? 1 : 0, impl_->setTimeFn ? 1 : 0, impl_->releaseNativeBuffer ? 1 : 0);

    impl_->message = "Native ReplayCore hooks installed after unique signature checks for Minecraft " +
        std::string(kTargetMinecraftVersion) + ". Capture: player/camera pose, nearby actors, world time/weather" +
        std::string(impl_->blockHooksInstalled ? ", block-edit events" : ", block hooks unavailable") +
        ". Playback: player pose, camera follow, time" + std::string(impl_->setTimeFn ? " (SetTime)," : ",") +
        " and weather in the isolated replay world. Block and entity reconstruction is not applied natively; files retain those events for the optional Script API fallback.";
    impl_->resetRuntimeMessage("IDLE", impl_->message);
    return impl_->statusLocked();
}

std::string ReplayCore::statusText() {
    std::lock_guard<std::recursive_mutex> lock(impl_->mutex);
    return impl_->statusLocked();
}

bool ReplayCore::startRecording(const std::string& path, const std::string& headerJson) {
    std::lock_guard<std::recursive_mutex> lock(impl_->mutex);
    if (!impl_->hooksInstalled || !impl_->recordingHooksReady) {
        impl_->resetRuntimeMessage("UNAVAILABLE", impl_->message.empty()
            ? "Native ReplayCore is not ready." : impl_->message);
        return false;
    }
    if (impl_->playbackLoaded) {
        impl_->resetRuntimeMessage("ERROR", "Stop replay playback before starting a recording.");
        return false;
    }
    if (impl_->inWorld && impl_->localPlayer) {
        return impl_->startRecordingLocked(path, headerJson);
    }
    // Arm for the next world. Create no file until the world loads, so an unused arm leaves no debris.
    if (path.size() < 4 || path.compare(path.size() - 4, 4, ".rbr") != 0) {
        impl_->resetRuntimeMessage("ERROR", "Recording path must end with .rbr");
        return false;
    }
    impl_->recordingPath = path;
    impl_->recordingHeader = headerJson;
    impl_->armed = true;
    impl_->resetRuntimeMessage("ARMED", "Recording is armed for the next world. Join a server or load a world; it finalizes when you leave.");
    return true;
}

bool ReplayCore::cancelArmedRecording() {
    std::lock_guard<std::recursive_mutex> lock(impl_->mutex);
    if (impl_->recording) {
        impl_->finalizeRecording(false);
        return true;
    }
    if (impl_->armed) {
        impl_->armed = false;
        impl_->resetRuntimeMessage("IDLE", "Armed recording cancelled.");
        return true;
    }
    return false;
}

bool ReplayCore::stopAndFinalizeRecording() {
    std::lock_guard<std::recursive_mutex> lock(impl_->mutex);
    if (!impl_->recording) {
        if (impl_->armed) return cancelArmedRecording();
        return false;
    }
    impl_->finalizeRecording(true);
    return impl_->state == "IDLE";
}

bool ReplayCore::preparePlayback(const std::string& path) {
    std::lock_guard<std::recursive_mutex> lock(impl_->mutex);
    if (!impl_->hooksInstalled || !impl_->playbackHooksReady) {
        impl_->resetRuntimeMessage("UNAVAILABLE", impl_->message.empty()
            ? "Native ReplayCore is not ready for playback." : impl_->message);
        return false;
    }
    if (impl_->recording || impl_->armed) {
        impl_->resetRuntimeMessage("ERROR", "Stop the active native recording before playing a replay.");
        return false;
    }
    PlaybackData data;
    std::string error;
    if (!readPlaybackFile(path, data, error)) {
        RLOG(ERROR, "preparePlayback failed path=%s error=%s", path.c_str(), error.c_str());
        impl_->resetRuntimeMessage("ERROR", error);
        return false;
    }
    RLOG(INFO, "preparePlayback path=%s playerSamples=%zu worldSamples=%zu durationMs=%lld", path.c_str(),
         data.players.size(), data.worlds.size(), static_cast<long long>(data.durationUs / 1000));
    impl_->playback = std::move(data);
    impl_->playbackLoaded = true;
    impl_->playing = false;
    impl_->paused = false;
    impl_->playbackPositionUs = 0;
    impl_->lastAppliedTimeTicks = -1;
    impl_->playbackPath = path;
    impl_->resetRuntimeMessage("LOADING", "Playback prepared. Waiting for the temporary replay world to load.");
    return true;
}

bool ReplayCore::setPaused(bool pause) {
    std::lock_guard<std::recursive_mutex> lock(impl_->mutex);
    if (!impl_->playbackLoaded) return false;
    if (pause) {
        if (!impl_->playing) return impl_->paused;
        impl_->playbackPositionUs = impl_->currentPlaybackUs();
        impl_->playing = false;
        impl_->paused = true;
        impl_->resetRuntimeMessage("PAUSED", "Replay paused.");
    } else {
        if (impl_->playing) return true;
        if (impl_->paused) {
            impl_->playClock = std::chrono::steady_clock::now();
            impl_->playStartUs = impl_->playbackPositionUs;
            impl_->playing = true;
            impl_->paused = false;
            impl_->resetRuntimeMessage("PLAYING", "Playing native replay in the temporary replay world.");
        } else if (impl_->state == "LOADING") {
            // The world is still loading; playback starts when the player exists.
            return true;
        } else {
            return false;
        }
    }
    return true;
}

bool ReplayCore::seekToMs(int64_t positionMs) {
    std::lock_guard<std::recursive_mutex> lock(impl_->mutex);
    if (!impl_->playbackLoaded) return false;
    const int64_t targetUs = std::clamp<int64_t>(positionMs * 1000LL, 0, impl_->playback.durationUs);
    impl_->playbackPositionUs = targetUs;
    if (impl_->playing) {
        impl_->playStartUs = targetUs;
        impl_->playClock = std::chrono::steady_clock::now();
    }
    if (impl_->localPlayer) impl_->applyPlaybackLocked(impl_->localPlayer, targetUs);
    return true;
}

bool ReplayCore::setSpeed(float newSpeed) {
    std::lock_guard<std::recursive_mutex> lock(impl_->mutex);
    if (!impl_->playbackLoaded || !std::isfinite(newSpeed)) return false;
    const float clamped = std::clamp(newSpeed, 0.1f, 8.0f);
    if (impl_->playing) {
        impl_->playbackPositionUs = impl_->currentPlaybackUs();
        impl_->playStartUs = impl_->playbackPositionUs;
        impl_->playClock = std::chrono::steady_clock::now();
    }
    impl_->speed = clamped;
    return true;
}

bool ReplayCore::stopPlayback() {
    std::lock_guard<std::recursive_mutex> lock(impl_->mutex);
    if (!impl_->playbackLoaded && impl_->state != "PAUSED" && impl_->state != "PLAYING") return false;
    impl_->playing = false;
    impl_->paused = false;
    impl_->playbackLoaded = false;
    impl_->playback = PlaybackData{};
    impl_->playbackPositionUs = 0;
    if (impl_->state != "UNAVAILABLE") {
        impl_->resetRuntimeMessage("IDLE", "Replay playback stopped. Exit the temporary replay world when ready.");
    }
    return true;
}

void ReplayCore::onClientUpdate(void* clientInstance) { impl_->onClientUpdateHook(clientInstance); }
bool ReplayCore::onTurnDelta(void* player, void* delta) {
    if (impl_->turnDeltaOrig) impl_->turnDeltaOrig(player, delta);
    return true;
}
int ReplayCore::onGetTime(void* level) { return impl_->timeOrig ? impl_->timeOrig(level) : 0; }
void ReplayCore::onStartDestroyBlock(void* gameMode, const void* position, uint8_t face) {
    impl_->recordBlock(position, "break");
    if (impl_->startDestroyGameOrig) {
        bool destroyed = false;
        impl_->startDestroyGameOrig(gameMode, position, face, &destroyed);
    }
}
void ReplayCore::onStopDestroyBlock(void* gameMode, const void* position) {
    impl_->recordBlock(position, "break");
    if (impl_->stopDestroyGameOrig) impl_->stopDestroyGameOrig(gameMode, position);
}
void ReplayCore::onStartBuildBlock(void* gameMode, const void* position, uint8_t face) {
    if (impl_->startBuildGameOrig) impl_->startBuildGameOrig(gameMode, position, face, 0);
    impl_->recordBlock(position, "place");
}

} // namespace rabbit
