#!/usr/bin/env powershell
# Снять фикстуру протокола с живого моста.
#
# Зачем скрипт: фикстура должна быть снята с настоящего :render-bridge,
# а не сочинена по схеме. Rust-клиент (задача 3 плана wgpu) будет
# разбирать именно этот файл, и любое расхождение формата всплывёт
# в его тестах, а не в догадках.
#
# Использование:
#   1. ./gradlew :render-bridge:run   (в отдельном окне)
#   2. powershell -File tools/capture_snapshot_fixture.ps1
#
# Утилита DX12-клиента --probe уже умеет снимать снапшот, но пишет
# свой формат. Здесь нужен сырой JSON-строкой, поэтому используется
# тот же TCP-протокол напрямую.

param(
    [int]$Port = 4747,
    [string]$Out = "render-snapshot-client/fixtures/snapshot-v1.json"
)

$ErrorActionPreference = "Stop"

$client = [System.Net.Sockets.TcpClient]::new()
try {
    $client.Connect("127.0.0.1", $Port)
    $stream = $client.GetStream()
    $reader = [System.IO.StreamReader]::new($stream, [System.Text.Encoding]::UTF8)
    $writer = [System.IO.StreamWriter]::new($stream, [System.Text.UTF8Encoding]::new($false))
    $writer.AutoFlush = $true

    # Мост присылает снапшот сам, без запроса: ждём первую строку.
    $line = $reader.ReadLine()
    if ([string]::IsNullOrWhiteSpace($line)) {
        throw "Мост закрыл соединение, не прислав снапшот"
    }

    $parsed = $line | ConvertFrom-Json
    if ($parsed.type -ne "SNAPSHOT") {
        throw "Ожидался SNAPSHOT, получено '$($parsed.type)'"
    }

    $target = Join-Path (Split-Path -Parent $PSScriptRoot) $Out
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $target) | Out-Null
    # Пишем ровно ту строку, что пришла по проводу: порядок полей и
    # представление null — часть контракта.
    [System.IO.File]::WriteAllText($target, $line + "`n", [System.Text.UTF8Encoding]::new($false))

    Write-Host "OK: $target"
    Write-Host "  systemId=$($parsed.systemId) sequence=$($parsed.sequence) ships=$($parsed.ships.Count) bodies=$($parsed.bodies.Count)"
}
finally {
    $client.Dispose()
}
