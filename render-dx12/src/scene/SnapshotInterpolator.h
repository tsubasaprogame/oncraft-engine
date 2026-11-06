#pragma once

#include <cstdint>
#include <optional>

#include "scene/Snapshot.h"

class SnapshotInterpolator {
public:
    explicit SnapshotInterpolator(std::int64_t tickNanos = 33'333'333LL)
        : tickNanos_(tickNanos) {}

    void offer(const Snapshot& snapshot, std::int64_t nowNanos);
    std::optional<Snapshot> sample(std::int64_t nowNanos) const;

private:
    std::int64_t tickNanos_;
    std::optional<Snapshot> previous_;
    std::optional<Snapshot> current_;
    std::int64_t receivedAt_ = 0;
};
