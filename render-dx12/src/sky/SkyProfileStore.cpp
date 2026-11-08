#include "sky/SkyProfile.h"

#include <fstream>
#include <iterator>
#include <ostream>
#include <string>

SkyProfileStore::SkyProfileStore(
    SkyProfile initial,
    std::filesystem::path watchedPath,
    bool watch,
    std::ostream* warnings,
    Clock clock)
    : lastValid_(std::move(initial)),
      watchedPath_(std::move(watchedPath)),
      watch_(watch && !watchedPath_.empty()),
      warnings_(warnings),
      clock_(std::move(clock)) {
    if (!clock_) clock_ = [] { return std::chrono::steady_clock::now(); };
    lastCheck_ = clock_() - std::chrono::seconds(1);
}

const SkyProfile& SkyProfileStore::current() {
    if (!watch_) return lastValid_;
    const auto now = clock_();
    if (now - lastCheck_ < std::chrono::seconds(1)) return lastValid_;
    lastCheck_ = now;

    std::error_code error;
    const auto writeTime = std::filesystem::last_write_time(watchedPath_, error);
    if (error) {
        if (warnings_) *warnings_ << "Sky profile is unavailable: " << watchedPath_.string() << '\n';
        return lastValid_;
    }
    if (hasLastWrite_ && writeTime == lastWrite_) return lastValid_;
    lastWrite_ = writeTime;
    hasLastWrite_ = true;

    try {
        std::ifstream input(watchedPath_, std::ios::binary);
        if (!input) throw std::runtime_error("file open failed");
        const std::string text{std::istreambuf_iterator<char>(input), std::istreambuf_iterator<char>()};
        lastValid_ = parseSkyProfile(text);
    } catch (const std::exception& failure) {
        if (warnings_) {
            *warnings_ << "Sky profile was not replaced: " << watchedPath_.string()
                       << ": " << failure.what() << '\n';
        }
    }
    return lastValid_;
}
