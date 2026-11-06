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

    sock_ = reinterpret_cast<void*>(sock);
    running_ = true;
    reader_ = std::thread(&BridgeClient::readerLoop, this);
    connected_ = true;
    return true;
}

void BridgeClient::disconnect() {
    running_ = false;
    connected_ = false;

    // Разблокируем recv в reader-треде, иначе join повиснет навечно
    if (sock_) {
        shutdown(static_cast<SOCKET>(reinterpret_cast<uintptr_t>(sock_)), SD_BOTH);
        closesocket(static_cast<SOCKET>(reinterpret_cast<uintptr_t>(sock_)));
        sock_ = nullptr;
    }

    if (reader_.joinable()) {
        reader_.join();
    }

    WSACleanup();
}

bool BridgeClient::isConnected() const {
    return connected_.load();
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
    if (!sock_) {
        connected_ = false;
        return;
    }
    SOCKET sock = static_cast<SOCKET>(reinterpret_cast<uintptr_t>(sock_));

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

                if (j.contains("ships") || j.contains("sequence")) {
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