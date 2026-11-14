# Windows Sandbox acceptance

Живые GPU-проверки после сбоя `dxgmms2.sys` выполняются только здесь:
`<VGpu>Disable</VGpu>`, DX12 — на программном WARP, сеть выключена,
исходники подключены read-only.

| Профиль | Что проверяет | Запуск |
|---|---|---|
| `oncraft-warp.wsb` | C++ `render-dx12`: CTest, meshlet, Hi-Z/LOD | `powershell -File sandbox/launch-sandbox.ps1` |
| `oncraft-rust-warp.wsb` | Rust/wgpu: все пайплайны и WGSL на DX12/WARP, demo без моста | `powershell -File sandbox/launch-rust-sandbox.ps1` |

Результаты пишутся в `sandbox/results/` (папка в `.gitignore`):

- `rust-dx12-warp.txt` — stdout/stderr клиента;
- `rust-dx12-warp-pass.txt` — маркер успеха;
- `rust-sandbox-error.txt` — причина отказа;
- `rust-sandbox-transcript.txt` — транскрипт PowerShell.

Для Rust-профиля сначала соберите release-клиент:

```bat
cd render-client-rs
cargo build --release -p oncraft-native
```

Лаунчер сам положит `vcruntime140.dll` рядом с exe: в чистой песочнице нет
MSVC runtime. Гость выключается в конце прогона, чтобы не оставлять VM на
8 ГБ.

Проверка контракта без запуска VM:

```bat
python sandbox\tests\test_sandbox_contract.py
```
