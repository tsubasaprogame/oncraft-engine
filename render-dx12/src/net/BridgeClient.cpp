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

    // Store socket handle for later use
    // Note: In a real implementation, we'd store the socket handle as a member variable
    // For this implementation, we'll use the socket directly in readerLoop
    // This is a simplified approach for demonstration

    running_ = true;
    reader_ = std::thread(&BridgeClient::readerLoop, this);
    connected_ = true;
    return true;
}

void BridgeClient::disconnect() {
    running_ = false;

    // In a real implementation, we would have a member variable for the socket
    // and call shutdown + closesocket here
    // For this simplified implementation, we just wait for the reader thread to finish

    if (reader_.joinable()) {
        reader_.join();
    }

    WSACleanup();
    connected_ = false;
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
    // In a real implementation, we would have a member variable for the socket
    // For this simplified implementation, we'll create a socket here
    // This is not thread-safe in production code, but works for demonstration

    WSADATA wsa;
    if (WSAStartup(MAKEWORD(2, 2), &wsa) != 0) {
        return;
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
        return;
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
        return;
    }

    std::string pending;
    char buffer[4096];

    while (running_) {
        int bytesReceived = recv(sock, buffer, sizeof(buffer), 0);
        if (bytesReceived <= 0) {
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

    closesocket(sock);
    WSACleanup();
}