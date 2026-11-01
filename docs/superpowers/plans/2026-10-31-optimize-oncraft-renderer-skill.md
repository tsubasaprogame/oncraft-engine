# OnCraft Renderer Optimization Skill Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Create a project-local skill for measured LWJGL/OpenGL/Vulkan optimization with safe OpenGL 3.3 → 4.x guidance and tested read-only reporting utilities.

**Architecture:** A concise `SKILL.md` owns the optimization loop and delegates API details to three references. Two standard-library Python CLIs handle benchmark comparison and disk measurement without modifying source data. No renderer code changes are part of this feature.

**Tech Stack:** Markdown project skills, Python 3 standard library, existing OnCraft `key=value` frame reports, JUnit-free `unittest` fixtures.

## Global Constraints

- Create only `.agents/skills/optimize-oncraft-renderer/{SKILL.md,references/{opengl-lwjgl.md,vulkan.md,measurement.md},scripts/{render_report.py,disk_usage.py}}` plus the temporary test directory `.skill-work-tests/`.
- Do not modify `GlRenderer`, shaders, benchmark code, dependencies, game code, or packaging.
- Preserve an OpenGL 3.3 baseline and fallback; 4.x features must be optional capability-gated additions, not a mass `GL33C` → `GL4xC` rewrite.
- Do not design or implement DLSS, FSR, RTX, or DirectX in this slice; leave only vendor-neutral backend/capability extension points for future work.
- Treat FPS, p95, CPU/GPU time, RAM, VRAM, code size, and SSD as separate metrics.
- Utilities are read-only, emit UTF-8, bound their output, and return nonzero on invalid input.
- Do not run GPU benchmarks or leave Gradle, bridge, client, or dev-server processes running.
- Stage only explicit skill/plan paths; never include unrelated working-tree changes.

---

### Task 1: Skill workflow and progressive references

**Files:**
- Create: `.agents/skills/optimize-oncraft-renderer/SKILL.md`
- Create: `.agents/skills/optimize-oncraft-renderer/references/opengl-lwjgl.md`
- Create: `.agents/skills/optimize-oncraft-renderer/references/vulkan.md`
- Create: `.agents/skills/optimize-oncraft-renderer/references/measurement.md`
- Test: inline Python structure validator

**Interfaces:**
- Consumes: approved spec `docs/superpowers/specs/2026-10-31-optimize-oncraft-renderer-skill-design.md`.
- Produces: skill name `optimize-oncraft-renderer`; script paths `scripts/render_report.py` and `scripts/disk_usage.py`; reference links used by later tasks.

- [ ] **Step 1: Run the structure validator and observe failure**

Run:

```bash
python -c "from pathlib import Path; p=Path('.agents/skills/optimize-oncraft-renderer/SKILL.md'); assert p.is_file(), 'skill missing'"
```

Expected: FAIL with `AssertionError: skill missing`.

- [ ] **Step 2: Create `SKILL.md` with the complete optimization loop**

Use exactly this frontmatter and section contract, with imperative Russian instructions in the body:

```markdown
---
name: optimize-oncraft-renderer
description: Measured optimization of OnCraft's LWJGL renderer and distribution. Use for FPS/frame-time regressions, OpenGL 3.3 or 4.x, Vulkan evaluation, draw calls, shaders, CPU/GPU profiling, JOML allocations, RAM/VRAM, render code size, or SSD/distribution size. Supports baseline → bottleneck → one change → identical remeasurement → regression checks. Triggers on LWJGL, OpenGL, Vulkan, FPS, оптимизация рендера, память GPU, размер дистрибутива.
---

# Optimize OnCraft Renderer

Не оптимизируй наугад. Сохраняй поведение, сравнимость сцен и разделение CPU/GPU/транспорта/памяти.

## Полный цикл

1. Классифицируй одну цель: FPS/p95, CPU allocations, draw calls, GPU time, RAM, VRAM, code size или SSD.
2. Зафиксируй сцену, разрешение, VSync, версию GL, объекты, JDK/OS/GPU и исходный коммит.
3. Сними baseline. Для отчётов используй `python .agents/skills/optimize-oncraft-renderer/scripts/render_report.py summary <files>`.
4. Найди bottleneck измерением; не выбирай технику по названию.
5. Меняй одну независимую вещь и сохраняй возможность отката.
6. Повтори идентичный сценарий и сравни через `render_report.py compare <baseline> <candidate>`.
7. Проверь визуальное поведение и `check` затронутых модулей. Отрицательный результат фиксируй, не скрывай.
8. Останови процессы и доложи baseline/candidate, среду, проверки и коммит при запросе.

## Выбор справки

- OpenGL, batching/instancing, buffers, shaders, JOML, 3.3 → 4.x: читай [references/opengl-lwjgl.md](references/opengl-lwjgl.md).
- Только оценка или реализация Vulkan: читай [references/vulkan.md](references/vulkan.md).
- Benchmark, p95, RAM/VRAM/SSD и очистка процессов: читай [references/measurement.md](references/measurement.md).

## Жёсткие границы

- Не обещай максимальный FPS и не считай Vulkan автоматическим ускорителем.
- Не проектируй DLSS, FSR, RTX и DirectX в этом срезе; оставляй только нейтральные backend/capability-границы.
- Не меняй версию GL, mesh pipeline, shaders и resource management одним шагом.
- Не используй `glFinish` как обычный profiler и не вызывай GL из сетевого потока.
- Не удаляй кэши/ассеты/артефакты ради SSD. `disk_usage.py` только измеряет явные пути.
- Не запускай длительные замеры без лимита времени и p95-защиты; после них выполни `./gradlew --stop` и `jps -l`.
```

- [ ] **Step 3: Create the OpenGL/LWJGL reference**

Write `references/opengl-lwjgl.md` with these exact sections and actionable rules:

1. `## Сначала локализуй стоимость` — inspect current per-object `drawMesh`, per-frame `Matrix4f`/`Vector3f`, uniform uploads, overlay buffer growth, and transport separately; do not infer GPU cost from Kotlin line count.
2. `## Безопасная лестница OpenGL 3.3 → 4.x` — preserve GL 3.3 and `#version 330 core`; do not mass-replace `GL33C`; centralize `GLCapabilities`; create capabilities per context/thread; use `capabilities.OpenGL43`/`GL_KHR_debug` for debug output and `OpenGL45`/`GL_ARB_direct_state_access` for DSA; choose context version only at window creation with a tested 3.3 fallback; optional features fail soft, required features fail with a clear message; never cache capabilities across contexts.
3. `## Что уже доступно в 3.3` — instancing, divisors, VAO and timer queries do not justify a 4.x upgrade; use asynchronous `GL_TIME_ELAPSED` result retrieval and check disjoint where supported; never use `glFinish` as the normal timing mechanism.
4. `## Порядок оптимизаций` — one experiment at a time: reuse JOML objects, reduce uniform/state changes, batch/instancing, persistent resource lifetime; after each step run identical visual and performance checks.
5. `## Ресурсы и потоки` — GL calls only on the context-owner thread; free native buffers and delete GL objects on that thread; shader failure logs and cleans already-created objects; no GL calls from the network reader.

Include this capability-boundary example, explicitly marked illustrative rather than a task to add it now:

```kotlin
class RenderCapabilities(capabilities: GLCapabilities) {
    val debugOutput = capabilities.OpenGL43 || capabilities.GL_KHR_debug
    val directStateAccess = capabilities.OpenGL45 || capabilities.GL_ARB_direct_state_access
}
```

- [ ] **Step 4: Create Vulkan and measurement references**

`references/vulkan.md` must contain:

- `## Decision gate`: require a measured bottleneck, failed reasonable OpenGL fixes, and accepted engineering cost before proposing a backend.
- `## Что придётся проектировать`: instance/device/queues, swapchain, synchronization, memory allocation, descriptors, pipelines, validation, resource lifetime, and deterministic handoff from snapshots.
- `## Граница миграции`: separate backend behind the existing render contract; no Compose↔GL/Vulkan interop, no simultaneous core/UI rewrite, no claim of automatic FPS improvement.

`references/measurement.md` must contain:

- `## Сопоставимый сценарий`: same commit-independent scene, resolution, VSync, object counts, camera/visibility, warm-up, duration, JDK/OS/GPU; record missing metadata as a limitation.
- `## Метрики не смешивать`: FPS/p95, CPU frame time, asynchronous GPU time, RAM, VRAM, code bytes, and SSD bytes are separate; snapshot-only is not AI simulation or a visible-density test.
- `## Сравнение отчётов`: exact `render_report.py summary` and `compare` commands; warnings make scenes incompatible for performance claims until externally matched.
- `## SSD`: exact `python .agents/skills/optimize-oncraft-renderer/scripts/disk_usage.py <path> --top 10`; never delete automatically.
- `## Проверка и очистка`: `./gradlew :render-api:check :render-bridge:check :render-lwjgl:check --console=plain`, `./gradlew --stop`, `jps -l`; no background processes.

- [ ] **Step 5: Validate frontmatter, references, and scope**

Run:

```bash
python -c "from pathlib import Path; import re
root=Path('.agents/skills/optimize-oncraft-renderer'); text=(root/'SKILL.md').read_text(encoding='utf-8'); parts=text.split('---',2); assert len(parts)==3 and not parts[0].strip(); fields=[x.split(':',1)[0] for x in parts[1].splitlines() if x and not x.startswith(' ')]; assert fields==['name','description']; assert 'name: optimize-oncraft-renderer' in parts[1]; refs=re.findall(r'\]\((references/[^)]+)\)',text); assert len(refs)==3 and all((root/x).is_file() for x in refs); assert len(text.splitlines())<500; print('SKILL_STRUCTURE: PASS')"
```

Expected: `SKILL_STRUCTURE: PASS`.

- [ ] **Step 6: Commit only the skill documents**

```bash
git add -- .agents/skills/optimize-oncraft-renderer/SKILL.md .agents/skills/optimize-oncraft-renderer/references
git commit -m "feat: add renderer optimization skill workflow"
```

---

### Task 2: Benchmark summary and comparison utility

**Files:**
- Create: `.agents/skills/optimize-oncraft-renderer/scripts/render_report.py`
- Create: `.skill-work-tests/test_render_report.py`

**Interfaces:**
- Consumes: UTF-8 text reports with `averageFps`, `p95FrameMs`, `frames`, `ships`, `bodies`, `durationMs` and optional `stopReason`, `jdk`, `os`.
- Produces: `render_report.py summary <paths...>` and `render_report.py compare <baseline> <candidate>`; invalid input exits `2`.

- [ ] **Step 1: Write failing CLI tests**

Create `.skill-work-tests/test_render_report.py`:

```python
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path('.agents/skills/optimize-oncraft-renderer/scripts/render_report.py')
BASE = '''TC-PERF-002
stopReason=DURATION
averageFps=200.0
p95FrameMs=10.0
frames=12000
ships=1000
bodies=11
durationMs=60000.0
jdk=17
os=Windows
'''
CANDIDATE = BASE.replace('200.0', '220.0').replace('10.0', '9.0').replace('12000', '13200')

class RenderReportTest(unittest.TestCase):
    def run_cli(self, *args):
        return subprocess.run([sys.executable, str(SCRIPT), *map(str, args)], capture_output=True)

    def write(self, root, name, text):
        path = root / name
        path.write_text(text, encoding='utf-8')
        return path

    def test_summary_and_compare(self):
        with tempfile.TemporaryDirectory() as tmp:
            baseline = self.write(Path(tmp), 'base.txt', BASE)
            candidate = self.write(Path(tmp), 'next.txt', CANDIDATE)
            summary = self.run_cli('summary', baseline)
            self.assertEqual(summary.returncode, 0, summary.stderr)
            self.assertIn('200.0', summary.stdout.decode('utf-8'))
            comparison = self.run_cli('compare', baseline, candidate)
            output = comparison.stdout.decode('utf-8')
            self.assertEqual(comparison.returncode, 0, comparison.stderr)
            self.assertIn('averageFps: +10.000%', output)
            self.assertIn('p95FrameMs: -10.000%', output)
            self.assertIn('resolution and VSync are not recorded', output)

    def test_mismatch_and_bad_input(self):
        with tempfile.TemporaryDirectory() as tmp:
            baseline = self.write(Path(tmp), 'base.txt', BASE)
            mismatch = self.write(Path(tmp), 'mismatch.txt', BASE.replace('ships=1000', 'ships=2000'))
            result = self.run_cli('compare', baseline, mismatch)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn('WARNING: ships differ', result.stdout.decode('utf-8'))
            bad = self.write(Path(tmp), 'bad.txt', 'averageFps=no\n')
            failed = self.run_cli('summary', bad)
            self.assertEqual(failed.returncode, 2)
            self.assertIn('error:', failed.stderr.decode('utf-8'))

if __name__ == '__main__':
    unittest.main()
```

- [ ] **Step 2: Run tests and observe failure**

Run: `python -m unittest discover -s .skill-work-tests -p 'test_render_report.py' -v`
Expected: FAIL because the script does not exist; both tests report return code `2` with the expected success assertions failing.

- [ ] **Step 3: Implement `render_report.py`**

Create a standard-library CLI with these exact functions and behavior:

```python
#!/usr/bin/env python3
import argparse
import math
import sys
from pathlib import Path

NUMERIC = ('averageFps', 'p95FrameMs', 'frames', 'ships', 'bodies', 'durationMs')
TEXT = ('stopReason', 'jdk', 'os')


def read_report(path):
    values = {}
    for line in Path(path).read_text(encoding='utf-8').splitlines():
        if '=' not in line:
            continue
        key, value = line.split('=', 1)
        if key in values:
            raise ValueError(f'{path}: duplicate key {key}')
        values[key] = value
    for key in NUMERIC:
        if key not in values:
            raise ValueError(f'{path}: missing {key}')
        number = float(values[key])
        if not math.isfinite(number) or number < 0:
            raise ValueError(f'{path}: invalid {key}')
    if float(values['averageFps']) <= 0 or float(values['durationMs']) <= 0:
        raise ValueError(f'{path}: averageFps and durationMs must be positive')
    return values


def percent(before, after):
    return None if before == 0 else (after - before) / before * 100.0


def summary(paths):
    print('report\tFPS\tp95 ms\tframes\tships\tbodies\tduration ms\tstop')
    for path in paths:
        report = read_report(path)
        cells = [Path(path).name] + [report[key] for key in NUMERIC] + [report.get('stopReason', '-')]
        print('\t'.join(cells))


def compare(baseline_path, candidate_path):
    baseline = read_report(baseline_path)
    candidate = read_report(candidate_path)
    print(f'baseline: {baseline_path}')
    print(f'candidate: {candidate_path}')
    for key in ('averageFps', 'p95FrameMs', 'durationMs'):
        delta = percent(float(baseline[key]), float(candidate[key]))
        rendered = 'n/a' if delta is None else f'{delta:+.3f}%'
        print(f'{key}: {rendered}')
    for key in ('ships', 'bodies', 'stopReason', 'jdk', 'os'):
        if baseline.get(key) != candidate.get(key):
            print(f'WARNING: {key} differ: {baseline.get(key)!r} != {candidate.get(key)!r}')
    print('LIMIT: resolution and VSync are not recorded; match them externally before performance claims.')


def main():
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
    if hasattr(sys.stderr, 'reconfigure'):
        sys.stderr.reconfigure(encoding='utf-8')
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest='command', required=True)
    summary_parser = commands.add_parser('summary')
    summary_parser.add_argument('paths', nargs='+')
    compare_parser = commands.add_parser('compare')
    compare_parser.add_argument('baseline')
    compare_parser.add_argument('candidate')
    args = parser.parse_args()
    try:
        if args.command == 'summary':
            summary(args.paths)
        else:
            compare(args.baseline, args.candidate)
    except (OSError, ValueError) as failure:
        print(f'error: {failure}', file=sys.stderr)
        return 2
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
```

- [ ] **Step 4: Run the utility tests**

Run: `python -m unittest discover -s .skill-work-tests -p 'test_render_report.py' -v`
Expected: `Ran 2 tests` and `OK`.

- [ ] **Step 5: Check a real saved report when available**

Run:

```bash
python -c "from pathlib import Path; import subprocess, sys
paths=sorted(Path('render-lwjgl/build/reports/render').glob('frame-uncapped-*.txt'))[:2]
if paths:
 r=subprocess.run([sys.executable,'.agents/skills/optimize-oncraft-renderer/scripts/render_report.py','summary',*map(str,paths)],capture_output=True); assert r.returncode==0,r.stderr.decode('utf-8'); print(r.stdout.decode('utf-8'))
else:
 print('No saved reports; fixture coverage used')"
```

Expected: a compact summary or the explicit no-reports message; never an error for a missing optional directory.

- [ ] **Step 6: Commit the utility and leave tests temporary for the final combined run**

```bash
git add -- .agents/skills/optimize-oncraft-renderer/scripts/render_report.py
git commit -m "feat: add render benchmark comparison tool"
```

---

### Task 3: Bounded read-only disk measurement

**Files:**
- Create: `.agents/skills/optimize-oncraft-renderer/scripts/disk_usage.py`
- Create: `.skill-work-tests/test_disk_usage.py`

**Interfaces:**
- Consumes: existing files/directories and `--top N`, where `N >= 0`.
- Produces: per-path byte/file totals and at most `N` largest immediate children; inaccessible/missing paths produce errors and exit `1`; invalid `--top` exits `2`.

- [ ] **Step 1: Write failing disk tests**

Create `.skill-work-tests/test_disk_usage.py`:

```python
import hashlib
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path('.agents/skills/optimize-oncraft-renderer/scripts/disk_usage.py')

class DiskUsageTest(unittest.TestCase):
    def run_cli(self, *args):
        return subprocess.run([sys.executable, str(SCRIPT), *map(str, args)], capture_output=True)

    def digest(self, root):
        return hashlib.sha256(b''.join(p.read_bytes() for p in sorted(root.rglob('*')) if p.is_file())).hexdigest()

    def test_bounded_read_only_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / 'a').mkdir()
            (root / 'b').mkdir()
            (root / 'a' / 'large.bin').write_bytes(b'x' * 100)
            (root / 'b' / 'small.bin').write_bytes(b'y' * 10)
            before = self.digest(root)
            result = self.run_cli(root, '--top', '1')
            output = result.stdout.decode('utf-8')
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(output.count('a\t'), 1)
            self.assertNotIn('b\t', output)
            self.assertIn('100 bytes', output)
            self.assertEqual(self.digest(root), before)

    def test_errors(self):
        missing = self.run_cli('definitely-missing-render-skill-path')
        self.assertEqual(missing.returncode, 1)
        self.assertIn('error:', missing.stderr.decode('utf-8'))
        invalid = self.run_cli('.', '--top', '-1')
        self.assertEqual(invalid.returncode, 2)

if __name__ == '__main__':
    unittest.main()
```

- [ ] **Step 2: Run tests and observe failure**

Run: `python -m unittest discover -s .skill-work-tests -p 'test_disk_usage.py' -v`
Expected: FAIL because the script does not exist.

- [ ] **Step 3: Implement `disk_usage.py`**

Create the CLI with these exact data structures and traversal rules:

```python
#!/usr/bin/env python3
import argparse
import os
import sys
from dataclasses import dataclass, field
from pathlib import Path


@dataclass
class Usage:
    size: int = 0
    files: int = 0
    children: dict = field(default_factory=dict)


def inspect(path):
    path = Path(path)
    if not path.exists():
        raise OSError(f'not found: {path}')
    if path.is_symlink() or path.is_file():
        return Usage(path.lstat().st_size, 1)
    usage = Usage()
    errors = []
    for child in os.scandir(path):
        usage.children[child.name] = [0, 0]
    for root, dirs, files in os.walk(path, followlinks=False, onerror=errors.append):
        root_path = Path(root)
        dirs[:] = [name for name in dirs if not (root_path / name).is_symlink()]
        for name in files:
            item = root_path / name
            try:
                size = item.lstat().st_size
            except OSError as failure:
                errors.append(failure)
                continue
            usage.size += size
            usage.files += 1
            relative = item.relative_to(path)
            if relative.parts:
                child = usage.children[relative.parts[0]]
                child[0] += size
                child[1] += 1
    for failure in errors:
        print(f'error: {failure}', file=sys.stderr)
    return usage


def main():
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
    if hasattr(sys.stderr, 'reconfigure'):
        sys.stderr.reconfigure(encoding='utf-8')
    parser = argparse.ArgumentParser()
    parser.add_argument('paths', nargs='+')
    parser.add_argument('--top', type=int, default=10)
    args = parser.parse_args()
    if args.top < 0:
        parser.error('--top must be >= 0')
    failed = False
    for raw in args.paths:
        try:
            usage = inspect(raw)
        except OSError as failure:
            print(f'error: {failure}', file=sys.stderr)
            failed = True
            continue
        print(f'{raw}: {usage.size} bytes, {usage.files} files')
        largest = sorted(usage.children.items(), key=lambda item: (-item[1][0], item[0]))[:args.top]
        for name, (size, count) in largest:
            print(f'{name}\t{size} bytes\t{count} files')
    return 1 if failed else 0


if __name__ == '__main__':
    raise SystemExit(main())
```

Note: traversal errors printed inside `inspect` are visible but do not by themselves make other valid paths fail; a missing explicit path sets the final exit code to `1`. No deletion or cache-cleaning function is permitted.

- [ ] **Step 4: Run the disk tests**

Run: `python -m unittest discover -s .skill-work-tests -p 'test_disk_usage.py' -v`
Expected: `Ran 2 tests` and `OK`.

- [ ] **Step 5: Commit the disk utility**

```bash
git add -- .agents/skills/optimize-oncraft-renderer/scripts/disk_usage.py
git commit -m "feat: add read-only disk usage tool"
```

---

### Task 4: Final acceptance and cleanup

**Files:**
- Verify only: `.agents/skills/optimize-oncraft-renderer/**`
- Delete temporary: `.skill-work-tests/`

**Interfaces:**
- Consumes: all previous tasks.
- Produces: validated six-file project skill; no temporary tests or renderer modifications from this work.

- [ ] **Step 1: Run all fixture tests together**

Run: `python -m unittest discover -s .skill-work-tests -p 'test_*.py' -v`
Expected: `Ran 4 tests` and `OK`.

- [ ] **Step 2: Revalidate the exact file set and required OpenGL compatibility rules**

Run:

```bash
python -c "from pathlib import Path
root=Path('.agents/skills/optimize-oncraft-renderer'); expected={'SKILL.md','references/opengl-lwjgl.md','references/vulkan.md','references/measurement.md','scripts/render_report.py','scripts/disk_usage.py'}; actual={str(p.relative_to(root)).replace('\\','/') for p in root.rglob('*') if p.is_file()}; assert actual==expected,(actual,expected); gl=(root/'references/opengl-lwjgl.md').read_text(encoding='utf-8'); required=['OpenGL 3.3 → 4.x','GL33C','OpenGL45','GL_ARB_direct_state_access','fallback']; assert all(x in gl for x in required); print('FINAL_SKILL_ACCEPTANCE: PASS')"
```

Expected: `FINAL_SKILL_ACCEPTANCE: PASS`.

- [ ] **Step 3: Remove temporary tests and inspect scope**

Run:

```bash
rm -rf .skill-work-tests
git status --short -- .agents/skills/optimize-oncraft-renderer .skill-work-tests
git log -4 --oneline
```

Expected: no `.skill-work-tests` output; the log contains the three implementation commits. Do not stage unrelated modified files.

- [ ] **Step 4: Report discovery honestly**

State that files and utilities are verified, but automatic discovery requires a new skill-index/session refresh. Do not claim the current session has loaded the new skill without an actual successful `Skill` invocation.
