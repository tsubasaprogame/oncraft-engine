# Windows Sandbox acceptance

Живые GPU-проверки после сбоя `dxgmms2.sys` выполняются только здесь:
`<VGpu>Disable</VGpu>`, DX12 — на программном WARP, сеть выключена,
исходники подключены read-only.

| Профиль | Что проверяет | Запуск |
|---|---|---|
| `oncraft-warp.wsb` | C++ `render-dx12`: CTest, empty/interaction captures, live bridge gate, meshlet, Hi-Z/LOD | `powershell -File sandbox/launch-sandbox.ps1` |
| `oncraft-rust-warp.wsb` | Rust/wgpu: все пайплайны и WGSL на DX12/WARP, demo без моста | `powershell -File sandbox/launch-rust-sandbox.ps1` |

C++-профиль требует на хосте:

```bat
cmake --build render-dx12\build --config Debug
gradlew.bat :render-bridge:installDist
```

Лаунчер сам подключает Python 3.13, JDK 21, Debug CRT и bridge distribution;
на хосте создаётся только бинарь, D3D12 device — никогда. Внутри гостя мост
запускается из distribution и слушает loopback: `live_interactions.py`
проходит полный путь landing → facility → dialogue → takeoff.

Результаты пишутся в `sandbox/results/` (папка в `.gitignore`):

- `empty-activities.png/.txt`, `interaction-*.png`, `live-*.png` — кадры C++;
- `planet-meshlet-*.json` — отчёты WARP meshlet/Hi-Z/LOD;
- `live-interactions.log`, `bridge-interactions.log` — живой гейт;
- `rust-dx12-warp.txt`, `rust-dx12-warp-pass.txt` — Rust DX12/WARP;
- `sandbox-error.txt` — причина отказа.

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
