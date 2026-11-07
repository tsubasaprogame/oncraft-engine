#include <winsock2.h>
#include <ws2tcpip.h>

#include <chrono>
#include <iostream>
#include <stdexcept>
#include <string>
#include <thread>

#include "net/BridgeClient.h"
#include "net/RenderCommand.h"

namespace {

void expect(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(message);
}

void sendAll(SOCKET socket, const std::string& text) {
    size_t offset = 0;
    while (offset < text.size()) {
        const int sent = send(socket, text.data() + offset, static_cast<int>(text.size() - offset), 0);
        if (sent <= 0) throw std::runtime_error("test server send failed");
        offset += static_cast<size_t>(sent);
    }
}

void testCommandRoundTrip() {
    WSADATA wsa = {};
    expect(WSAStartup(MAKEWORD(2, 2), &wsa) == 0, "test WSAStartup");
    const SOCKET listener = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    expect(listener != INVALID_SOCKET, "test listener socket");

    sockaddr_in address = {};
    address.sin_family = AF_INET;
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    address.sin_port = 0;
    expect(bind(listener, reinterpret_cast<sockaddr*>(&address), sizeof(address)) == 0, "test bind");
    int addressSize = sizeof(address);
    expect(getsockname(listener, reinterpret_cast<sockaddr*>(&address), &addressSize) == 0, "test port");
    expect(listen(listener, 1) == 0, "test listen");

    std::string received;
    std::exception_ptr serverFailure;
    std::thread server([&]() {
        try {
            const SOCKET connection = accept(listener, nullptr, nullptr);
            expect(connection != INVALID_SOCKET, "test accept");
            char buffer[1024];
            while (received.find('\n') == std::string::npos) {
                const int count = recv(connection, buffer, sizeof(buffer), 0);
                expect(count > 0, "test receive command");
                received.append(buffer, static_cast<size_t>(count));
            }
            const auto command = nlohmann::json::parse(received.substr(0, received.find('\n')));
            const std::string ack = nlohmann::json({
                {"schemaVersion", 1},
                {"commandId", command.at("commandId")},
                {"accepted", true},
                {"type", "COMMAND_ACK"},
            }).dump() + "\n";
            sendAll(connection, ack);
            closesocket(connection);
        } catch (...) {
            serverFailure = std::current_exception();
        }
    });

    {
        BridgeClient client("127.0.0.1", ntohs(address.sin_port));
        expect(client.connect(), "client connects to test server");
        expect(client.sendCommand(setAutopilotCommand("round-trip", 120, -40)),
               "sendCommand writes to the bridge socket");
        std::optional<CommandAck> ack;
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(2);
        while (!ack && std::chrono::steady_clock::now() < deadline) {
            ack = client.ackFor("round-trip");
            if (!ack) Sleep(10);
        }
        expect(ack.has_value(), "client stores command acknowledgement");
        expect(ack->accepted, "ack accepted value");
        client.disconnect();
        server.join();
        expect(!client.sendCommand(startTurnCommand("after-disconnect")),
               "disconnected client rejects writes");
    }
    closesocket(listener);
    WSACleanup();
    if (serverFailure) std::rethrow_exception(serverFailure);

    const auto command = nlohmann::json::parse(received.substr(0, received.find('\n')));
    expect(command.at("schemaVersion") == 1, "wire schema version");
    expect(command.at("kind") == "SET_AUTOPILOT", "wire command kind");
    expect(command.at("x") == 120 && command.at("y") == -40, "wire coordinates");
    expect(command.at("type") == "COMMAND", "wire message type");
}

} // namespace

int main() {
    try {
        testCommandRoundTrip();
        std::cout << "bridge_tests: 1 passed\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "bridge_tests: FAIL: " << error.what() << '\n';
        return 1;
    }
}
