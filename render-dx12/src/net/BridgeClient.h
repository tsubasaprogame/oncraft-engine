#pragma once

#include <atomic>
#include <mutex>
#include <optional>
#include <string>
#include <thread>
#include <unordered_map>

#include "net/RenderCommand.h"
#include "scene/Snapshot.h"

class BridgeClient {
public:
    BridgeClient(const std::string& host = "127.0.0.1", unsigned short port = 4747);
    ~BridgeClient();
    bool connect();
    void disconnect();
    bool isConnected() const;
    bool sendCommand(const RenderCommand& command);
    std::optional<CommandAck> ackFor(const std::string& commandId) const;
    Snapshot latest() const;
    unsigned long long snapshotsReceived() const;

private:
    void readerLoop();
    std::string host_;
    unsigned short port_;
    std::atomic<bool> running_{false};
    std::atomic<bool> connected_{false};
    std::thread reader_;
    mutable std::mutex mutex_;
    Snapshot latest_;
    unsigned long long received_ = 0;
    std::unordered_map<std::string, CommandAck> acknowledgements_;
    mutable std::mutex socketMutex_;
#ifdef _WIN32
    void* sock_ = nullptr;  // SOCKET (void* чтобы не тащить winsock2.h в заголовок)
#endif
};