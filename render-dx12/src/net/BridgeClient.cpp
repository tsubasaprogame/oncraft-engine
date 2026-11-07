#include "net/BridgeClient.h"
#include <winsock2.h>
#include <ws2tcpip.h>
#include <stdexcept>
#include <nlohmann/json.hpp>

BridgeClient::BridgeClient(const std::string& host, unsigned short port)
    : host_(host), port_(port) {}

BridgeClient::~BridgeClient() {
    disconnect();
}

bool BridgeClient::connect() {
    WSADATA wsa;
    if (WSAStartup(MAKEWORD(2, 2), &wsa) != 0) {
        return false;
    }

    struct addrinfo hints = {};
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;
    hints.ai_protocol = IPPROTO_TCP;

    struct addrinfo* result = nullptr;
    char portStr[16];
    sprintf_s(portStr, "%hu", port_);

    if (getaddrinfo(host_.c_str(), portStr, &hints, &result) != 0) {
        WSACleanup();
        return false;
    }

    SOCKET sock = INVALID_SOCKET;
    for (struct addrinfo* ptr = result; ptr != nullptr; ptr = ptr->ai_next) {
        sock = socket(ptr->ai_family, ptr->ai_socktype, ptr->ai_protocol);
        if (sock == INVALID_SOCKET) {
            continue;
        }

        if (::connect(sock, ptr->ai_addr, static_cast<int>(ptr->ai_addrlen)) == SOCKET_ERROR) {
            closesocket(sock);
            sock = INVALID_SOCKET;
            continue;
        }
        break;
    }

    freeaddrinfo(result);

    if (sock == INVALID_SOCKET) {
        WSACleanup();
        return false;
    }

    {
        std::lock_guard<std::mutex> lock(socketMutex_);
        sock_ = reinterpret_cast<void*>(sock);
    }
    running_ = true;
    connected_ = true;
    reader_ = std::thread(&BridgeClient::readerLoop, this);
    return true;
}

void BridgeClient::disconnect() {
    running_ = false;
    connected_ = false;

    // Разблокируем recv в reader-треде, иначе join повиснет навечно.
    {
        std::lock_guard<std::mutex> lock(socketMutex_);
        if (sock_) {
            shutdown(static_cast<SOCKET>(reinterpret_cast<uintptr_t>(sock_)), SD_BOTH);
            closesocket(static_cast<SOCKET>(reinterpret_cast<uintptr_t>(sock_)));
            sock_ = nullptr;
        }
    }

    if (reader_.joinable()) {
        reader_.join();
    }

    WSACleanup();
}

bool BridgeClient::isConnected() const {
    return connected_.load();
}

bool BridgeClient::sendCommand(const RenderCommand& command) {
    const std::string line = encodeCommand(command) + '\n';
    std::lock_guard<std::mutex> lock(socketMutex_);
    if (!connected_ || !sock_) return false;

    const SOCKET sock = static_cast<SOCKET>(reinterpret_cast<uintptr_t>(sock_));
    size_t offset = 0;
    while (offset < line.size()) {
        const int sent = send(sock, line.data() + offset, static_cast<int>(line.size() - offset), 0);
        if (sent <= 0) {
            connected_ = false;
            return false;
        }
        offset += static_cast<size_t>(sent);
    }
    return true;
}

std::optional<CommandAck> BridgeClient::ackFor(const std::string& commandId) const {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto found = acknowledgements_.find(commandId);
    if (found == acknowledgements_.end()) return std::nullopt;
    return found->second;
}

Snapshot BridgeClient::latest() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return latest_;
}

unsigned long long BridgeClient::snapshotsReceived() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return received_;
}

void BridgeClient::readerLoop() {
    SOCKET sock = INVALID_SOCKET;
    {
        std::lock_guard<std::mutex> lock(socketMutex_);
        if (sock_) sock = static_cast<SOCKET>(reinterpret_cast<uintptr_t>(sock_));
    }
    if (sock == INVALID_SOCKET) {
        connected_ = false;
        return;
    }

    // Таймаут recv: чтобы цикл мог заметить running_=false даже без disconnect
    DWORD timeoutMs = 500;
    setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, reinterpret_cast<const char*>(&timeoutMs), sizeof(timeoutMs));

    std::string pending;
    char buffer[4096];

    while (running_) {
        int bytesReceived = recv(sock, buffer, sizeof(buffer), 0);
        if (bytesReceived == 0) {
            connected_ = false;
            break;
        }
        if (bytesReceived < 0) {
            int err = WSAGetLastError();
            if (err == WSAETIMEDOUT || err == WSAEWOULDBLOCK) continue;
            connected_ = false;
            break;
        }

        pending.append(buffer, bytesReceived);

        size_t pos = 0;
        while (pos < pending.size()) {
            size_t newlinePos = pending.find('\n', pos);
            if (newlinePos == std::string::npos) {
                break;
            }

            std::string line = pending.substr(pos, newlinePos - pos);
            pos = newlinePos + 1;

            try {
                nlohmann::json j = nlohmann::json::parse(line);

                if (const auto ack = decodeCommandAck(j)) {
                    std::lock_guard<std::mutex> lock(mutex_);
                    acknowledgements_[ack->commandId] = *ack;
                } else if (j.contains("ships") || j.contains("sequence")) {
                    Snapshot snap = j.get<Snapshot>();

                    std::lock_guard<std::mutex> lock(mutex_);
                    if (isNewer(snap, latest_)) {
                        latest_ = snap;
                    }
                    received_++;
                }
            } catch (const std::exception&) {
                // Skip malformed JSON lines silently
            }
        }

        pending.erase(0, pos);
    }
}