# Living Starfield Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. For the OnCraft OWL brigade, execute one task per Issue and review the diff before starting the next Issue; do not use Kimi subagents.

**Goal:** Add a cinematic, astronomically grounded starfield to `:render-lwjgl` with real stellar directions, controllable parallax, a licensed Milky Way panorama, deep-sky sprites, tests, and measured performance.

**Architecture:** Build an offline Hipparcos-to-CSV pipeline and a tolerant Kotlin catalog reader. Render reliable nearby stars as one reusable 3D point batch, then add a translation-independent panorama and deep-sky billboards; neither sky layer writes depth or changes game state. Keep astronomical geometry real while exposing independent artistic brightness, saturation, glow, and parallax controls.

**Tech Stack:** Python 3 standard library, Kotlin 2.x, Java 17, JUnit 5, JOML, LWJGL/GLFW, OpenGL 3.3 core, Gradle/JaCoCo, STB Image.

## Global Constraints

- Spec: `docs/superpowers/specs/2026-11-04-living-starfield-design.md`; this stage is visual only. Real system maps and interstellar travel are out of scope.
- Modify only files listed by the current task. Do not change `render-api`, `render-bridge`, DTOs, network protocol, quests, ships, HUD models, saves, or game logic.
- Each OWL `agent-edit` Issue may touch at most **4 files**, including new files, and at most **200 added plus deleted lines**. File deletion, git commits, and push are forbidden. Tasks 7 and 10 are managed asset-ingestion jobs, not text-replacement jobs: generated catalog/binary size is validated by schema, dimensions, provenance, and SHA-256 rather than a line counter; their documentation still obeys the 200-line limit.
- Before the first OWL Issue, separately extend and test the existing OWL `agent-edit`/`EditSession` policy in `owl/oncraft_workflow.py` so it permits new files and four declared files. The current two-existing-file policy is not sufficient for this plan.
- Use OpenGL 3.3 core and `#version 330 core`; add no dependency and require no OpenGL 4.x feature.
- All GLFW/OpenGL calls stay on the GLFW render thread. Every renderer owns and releases its GL resources exactly once.
- Do not use random star positions or colors. Preserve real RA/Dec directions; use measured parallax and color index where available.
- Reject non-finite values, non-positive parallax, and parallax signal-to-noise below 5. A missing asset disables only its layer and leaves the current dark background operational.
- Sky rendering order: panorama/deep-sky sprites, 3D stars, world geometry, existing overlays/HUD. Sky layers never write depth.
- Do not create per-star Kotlin objects or allocate direct buffers per frame. Reuse CPU arrays, upload buffers, VAO/VBO, and shader programs.
- Preserve unrelated local changes, including docking documents, `.agents/`, `.skill-work/`, `RenderTcpServer.kt`, `Mesh.kt`, `GlRenderer.kt`, and the starfield spec.
- Binary assets enter only through the managed asset tasks with source URL, license, attribution, and SHA-256. Never create them through text replacement.
- No network access is allowed at game runtime or in unit/GL tests.
- After the last edit of every task run the full `:render-lwjgl:test`; a stale green run is not evidence.
- Do not commit. Finish each task with a scoped `git diff --check`, a scoped `git diff --stat`, test evidence, and reviewer approval.

## File Map

| File | Responsibility |
|---|---|
| `tools/star_catalog.py` | Offline Hipparcos parser, quality filter, deterministic selection, CSV writer |
| `tools/test_star_catalog.py` | Fixed-width parsing, quality, selection, and output tests |
| `render-lwjgl/src/main/resources/render/stars.csv` | Prepared real-star runtime catalog |
| `render-lwjgl/src/main/resources/render/star-catalog-license.md` | Catalog provenance, usage terms, input/output hashes |
| `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarCatalog.kt` | Immutable records and tolerant resource reader |
| `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarCatalogTest.kt` | Valid/invalid CSV behavior and bounded warnings |
| `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarCoordinates.kt` | RA/Dec conversion, compressed distance, apparent parallax position |
| `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarCoordinatesTest.kt` | Known directions, monotonic distance, parallax behavior |
| `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderOptions.kt` | Existing options plus `StarfieldOptions` parsing |
| `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderOptionsTest.kt` | Defaults, ranges, strict booleans, non-finite rejection |
| `render-lwjgl/build.gradle.kts` | Forward starfield system properties to the run task |
| `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarfieldRenderer.kt` | Reusable 3D point batch and GL ownership |
| `render-lwjgl/src/main/resources/render/star.vert` | Star position, size, and color vertex shader |
| `render-lwjgl/src/main/resources/render/star.frag` | Soft bounded stellar disc fragment shader |
| `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarfieldRendererTest.kt` | Hidden-context draw, empty catalog, repeated draw, cleanup |
| `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyDomeRenderer.kt` | Panorama and real-direction deep-sky billboards |
| `render-lwjgl/src/main/resources/render/sky.vert` | Panorama/billboard vertex shader |
| `render-lwjgl/src/main/resources/render/sky.frag` | Panorama/billboard color shader |
| `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyDomeRendererTest.kt` | Hidden-context layers, missing textures, cleanup |
| `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt` | Scene integration, layer order, resource ownership, visible attribution |
| `render-lwjgl/src/main/resources/render/milky-way.jpg` | Licensed 360-degree equatorial panorama |
| `render-lwjgl/src/main/resources/render/deep-sky.png` | Licensed deep-sky sprite atlas |
| `render-lwjgl/src/main/resources/render/sky-credits.txt` | User-visible complete attribution and license references |
| `docs/render-acceptance.md` | Final visual and comparable benchmark evidence |

## Shared Contracts

These declarations are normative. Later tasks must use these exact names and types.

```kotlin
data class StarRecord(
    val id: String,
    val raDegrees: Double,
    val decDegrees: Double,
    val parallaxMas: Double,
    val magnitude: Double,
    val colorIndex: Double?,
) {
    val distancePc: Double get() = 1_000.0 / parallaxMas
}

class StarCatalog private constructor(
    val stars: List<StarRecord>,
    val rejectedCount: Int,
) {
    companion object {
        fun load(
            stream: java.io.InputStream?,
            warning: (String) -> Unit = { System.err.println(it) },
        ): StarCatalog
    }
}

object StarCoordinates {
    const val SHELL_RADIUS: Float = 1_800f
    fun direction(raDegrees: Double, decDegrees: Double): org.joml.Vector3f
    fun renderDistance(parallaxMas: Double): Float
    fun apparentPosition(
        direction: org.joml.Vector3f,
        distance: Float,
        cameraPosition: org.joml.Vector3f,
        parallaxGain: Float,
        out: org.joml.Vector3f,
    ): org.joml.Vector3f
}

data class StarfieldOptions(
    val starsEnabled: Boolean = true,
    val skyEnabled: Boolean = true,
    val brightness: Float = 1f,
    val saturation: Float = 1f,
    val glow: Float = 0.35f,
    val parallaxGain: Float = 8f,
)

class StarfieldRenderer(catalog: StarCatalog) : java.io.Closeable {
    fun draw(
        cameraPosition: org.joml.Vector3f,
        viewProjection: org.joml.Matrix4f,
        options: StarfieldOptions,
    )
    override fun close()
}

class SkyDomeRenderer : java.io.Closeable {
    val attribution: String
    fun draw(
        viewProjectionWithoutTranslation: org.joml.Matrix4f,
        options: StarfieldOptions,
    )
    override fun close()
    companion object { fun fromResources(): SkyDomeRenderer }
}
```

The private constructor of `SkyDomeRenderer` is intentionally not part of the cross-task API: its GL tests use the internal test factory defined in Task 8. `StarfieldRenderer` must expose internal `vao`, `vbo`, and `program` integer properties for resource tests; production code must not mutate them.

Gradle commands below run from the repository root in Git Bash:

```bash
export JAVA_HOME='C:\Users\User\.jdks\ms-17.0.20.1'
export PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH"
```

---

### Task 1: Offline Hipparcos converter

**Files:**
- Create: `tools/star_catalog.py`
- Create: `tools/test_star_catalog.py`

**Interfaces:**
- Consumes: official `I/239/hip_main.dat` fixed-width records; no network access in the converter or tests.
- Produces: `python tools/star_catalog.py INPUT OUTPUT --limit 120000 --nearest 5000`; CSV header `id,ra_deg,dec_deg,parallax_mas,magnitude,color_index`; deterministic quality-filtered records.

- [ ] **Step 1: Write failing parser and selection tests**

Create `tools/test_star_catalog.py` using `unittest`. Build synthetic records with a helper so tests do not depend on a downloaded file:

```python
import csv
import io
import unittest
from star_catalog import convert_rows, parse_hipparcos


def hip_line(hip, ra, dec, plx, error, mag, bv):
    line = bytearray(b" " * 260)
    def put(start, end, value):
        encoded = str(value).encode("ascii")
        line[start:end] = encoded.rjust(end - start)[:end - start]
    put(8, 14, hip)
    put(41, 46, mag)
    put(51, 63, ra)
    put(63, 75, dec)
    put(79, 86, plx)
    put(119, 125, error)
    put(245, 251, bv)
    return line.decode("ascii")


class StarCatalogTest(unittest.TestCase):
    def test_fixed_width_fields_and_quality_filter(self):
        rows = [
            hip_line(1, "10.0", "-20.0", "100.0", "2.0", "3.5", "0.65"),
            hip_line(2, "20.0", "10.0", "-1.0", "0.2", "2.0", "0.10"),
            hip_line(3, "30.0", "5.0", "4.0", "2.0", "4.0", "1.20"),
        ]
        self.assertEqual([r.id for r in convert_rows(rows).stars], ["1"])
        self.assertEqual(convert_rows(rows).rejected, 2)

    def test_nearest_stars_survive_brightness_limit(self):
        rows = [hip_line(i, i, 0, 1, 0.1, 10, "") for i in range(1, 8)]
        rows[0] = hip_line(1, 1, 0, 1000, 1, 12, "")
        result = convert_rows(rows, limit=3, nearest=1)
        self.assertEqual([r.id for r in result.stars], ["1", "2", "3"])

    def test_csv_schema_and_empty_color(self):
        result = convert_rows([hip_line(7, 1, 2, 100, 1, 4, "")])
        output = io.StringIO()
        result.write_csv(output)
        row = list(csv.DictReader(io.StringIO(output.getvalue())))[0]
        self.assertEqual(row["id"], "7")
        self.assertEqual(row["color_index"], "")


if __name__ == "__main__":
    unittest.main()
```

- [ ] **Step 2: Run the tests and confirm the missing module failure**

Run: `cd tools && python -m unittest test_star_catalog.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'star_catalog'`.

- [ ] **Step 3: Implement the bounded deterministic converter**

Use the Hipparcos `I/239` byte positions documented in the official ReadMe: HIP `[8:14]`, V magnitude `[41:46]`, RA degrees `[51:63]`, Dec degrees `[63:75]`, parallax `[79:86]`, parallax error `[119:125]`, B-V `[245:251]`. Keep these offsets beside the parsing code and do not infer columns from delimiters.

Implement these complete public functions and a standard-library CLI:

```python
def parse_hipparcos(line):
    def number(start, end, required=True):
        raw = line[start:end].strip()
        if not raw and not required:
            return None
        value = float(raw)
        if not math.isfinite(value):
            raise ValueError("non-finite Hipparcos field")
        return value
    parallax = number(79, 86)
    error = number(119, 125)
    record = StarRecord(
        id=str(int(line[8:14])),
        ra_deg=number(51, 63),
        dec_deg=number(63, 75),
        parallax_mas=parallax,
        magnitude=number(41, 46),
        color_index=number(245, 251, required=False),
    )
    if parallax <= 0 or error <= 0 or parallax / error < 5:
        raise ValueError("unreliable parallax")
    if not 0 <= record.ra_deg < 360 or not -90 <= record.dec_deg <= 90:
        raise ValueError("coordinates outside catalog bounds")
    return record
```

```python
def convert_rows(lines, limit=120_000, nearest=5_000):
    accepted = []
    rejected = 0
    for line in lines:
        try:
            accepted.append(parse_hipparcos(line))
        except (ValueError, IndexError):
            rejected += 1
    by_distance = sorted(accepted, key=lambda r: (r.parallax_mas * -1, r.id))
    chosen = list(by_distance[:nearest])
    chosen_ids = {r.id for r in chosen}
    by_brightness = sorted(accepted, key=lambda r: (r.magnitude, r.id))
    for record in by_brightness:
        if len(chosen) >= limit:
            break
        if record.id not in chosen_ids:
            chosen.append(record)
            chosen_ids.add(record.id)
    chosen.sort(key=lambda r: int(r.id))
    return ConversionResult(chosen[:limit], rejected)
```

`StarRecord` and `ConversionResult` are frozen dataclasses. `ConversionResult.write_csv(stream)` writes the exact shared header with `lineterminator="\n"`, formats floats with `format(value, ".8g")`, and writes `None` color as an empty field. `main()` requires input/output paths, enforces `1 <= nearest <= limit`, opens input as ASCII and output as UTF-8 with `newline=""`, and prints `accepted=N rejected=M output=PATH`.

- [ ] **Step 4: Run converter tests and inspect the diff**

Run: `cd tools && python -m unittest test_star_catalog.py -v`
Expected: all tests PASS.

Run from repository root: `git diff --check -- tools/star_catalog.py tools/test_star_catalog.py && git diff --stat -- tools/star_catalog.py tools/test_star_catalog.py`
Expected: no whitespace errors; 2 files and no more than 200 added+deleted lines.

---

### Task 2: Tolerant Kotlin catalog reader

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarCatalog.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarCatalogTest.kt`

**Interfaces:**
- Consumes: Task 1 CSV schema.
- Produces: exact `StarRecord` and `StarCatalog.load` declarations from Shared Contracts.

- [ ] **Step 1: Write failing CSV tests**

```kotlin
class StarCatalogTest {
    @Test
    fun `loads valid rows and rejects damaged or unreliable rows`() {
        val csv = """
            id,ra_deg,dec_deg,parallax_mas,magnitude,color_index
            hip-1,10,-20,100,3.5,0.65
            hip-2,20,10,0,2,0.1
            hip-3,NaN,5,4,4,1.2
            broken,1
        """.trimIndent()
        val warnings = mutableListOf<String>()
        val catalog = StarCatalog.load(csv.byteInputStream(), warnings::add)
        assertEquals(listOf("hip-1"), catalog.stars.map { it.id })
        assertEquals(0.65, catalog.stars.single().colorIndex)
        assertEquals(3, catalog.rejectedCount)
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("rejected=3"))
    }

    @Test
    fun `missing resource is empty and emits one warning`() {
        val warnings = mutableListOf<String>()
        val catalog = StarCatalog.load(null, warnings::add)
        assertTrue(catalog.stars.isEmpty())
        assertEquals(0, catalog.rejectedCount)
        assertEquals(listOf("Star catalog is unavailable; using dark background"), warnings)
    }
}
```

Add a third test with 25 malformed rows and assert exactly one summary warning, not 25 row warnings. Include a blank color field and assert `colorIndex == null`.

- [ ] **Step 2: Run the test and verify compilation fails**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests org.oncraft.render.lwjgl.StarCatalogTest --console=plain`
Expected: FAIL because `StarCatalog` does not exist.

- [ ] **Step 3: Implement strict record parsing with one summary warning**

Read UTF-8 with `bufferedReader().useLines`. Require the exact header once, split rows with `split(',', limit=7)`, and reject rows whose size is not 6. Parse every numeric field with `toDouble()`, require `isFinite()`, require `0 <= ra < 360`, `-90 <= dec <= 90`, `parallaxMas > 0`, and non-empty `id`. Convert an empty color field to `null`. Catch `NumberFormatException` per row and increment `rejectedCount`; do not print per-row stack traces.

Use this immutable public model and distance contract:

```kotlin
data class StarRecord(
    val id: String,
    val raDegrees: Double,
    val decDegrees: Double,
    val parallaxMas: Double,
    val magnitude: Double,
    val colorIndex: Double?,
) {
    val distancePc: Double get() = 1_000.0 / parallaxMas
}
```

`load(null)` returns an empty catalog and the exact warning from the test. For a present stream, return `StarCatalog(stars.toList(), rejected)` and call `warning("Star catalog loaded=${stars.size} rejected=$rejected")` only when `rejected > 0`. Wrap an unreadable stream in one warning and return an empty catalog; do not throw into client startup.

- [ ] **Step 4: Run focused and full tests**

Run the focused command from Step 2. Expected: PASS.

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --console=plain`
Expected: `BUILD SUCCESSFUL` after the last edit.

Run: `git diff --check -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarCatalog.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarCatalogTest.kt && git diff --stat -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarCatalog.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarCatalogTest.kt`
Expected: 2 files, at most 200 changed lines, no whitespace errors.

---

### Task 3: Astronomical coordinates and parallax math

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarCoordinates.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarCoordinatesTest.kt`

**Interfaces:**
- Consumes: `StarRecord.parallaxMas`.
- Produces: exact `StarCoordinates` declarations from Shared Contracts; renderer-safe mutable `out` parameter.

- [ ] **Step 1: Write failing known-direction and parallax tests**

```kotlin
class StarCoordinatesTest {
    @Test
    fun `known equatorial directions use one right handed scene mapping`() {
        assertVector(1f, 0f, 0f, StarCoordinates.direction(0.0, 0.0))
        assertVector(0f, 0f, -1f, StarCoordinates.direction(90.0, 0.0))
        assertVector(0f, 1f, 0f, StarCoordinates.direction(0.0, 90.0))
    }

    @Test
    fun `distance compression is monotonic and bounded`() {
        val near = StarCoordinates.renderDistance(1_000.0)
        val far = StarCoordinates.renderDistance(1.0)
        assertTrue(near < far)
        assertTrue(near >= 500f && far < 1_500f)
    }

    @Test
    fun `near star shifts more and zero gain preserves direction`() {
        val direction = StarCoordinates.direction(0.0, 0.0)
        val camera = Vector3f(0f, 0f, 10f)
        val near = apparent(direction, 500f, camera, 8f)
        val far = apparent(direction, 1_400f, camera, 8f)
        assertTrue(near.z < far.z)
        val fixed = apparent(direction, 500f, camera, 0f)
        assertVector(StarCoordinates.SHELL_RADIUS, 0f, 0f, fixed)
    }

    private fun apparent(d: Vector3f, distance: Float, camera: Vector3f, gain: Float) =
        StarCoordinates.apparentPosition(d, distance, camera, gain, Vector3f())

    private fun assertVector(x: Float, y: Float, z: Float, actual: Vector3f) {
        assertEquals(x, actual.x, 0.0001f)
        assertEquals(y, actual.y, 0.0001f)
        assertEquals(z, actual.z, 0.0001f)
    }
}
```

- [ ] **Step 2: Run the test and verify compilation fails**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests org.oncraft.render.lwjgl.StarCoordinatesTest --console=plain`
Expected: FAIL because `StarCoordinates` does not exist.

- [ ] **Step 3: Implement pure math with no frame allocation in the output path**

```kotlin
object StarCoordinates {
    const val SHELL_RADIUS: Float = 1_800f

    fun direction(raDegrees: Double, decDegrees: Double): Vector3f {
        val ra = Math.toRadians(raDegrees)
        val dec = Math.toRadians(decDegrees)
        val radius = cos(dec)
        return Vector3f((radius * cos(ra)).toFloat(), sin(dec).toFloat(), (-radius * sin(ra)).toFloat())
    }

    fun renderDistance(parallaxMas: Double): Float {
        val distancePc = 1_000.0 / parallaxMas
        return (500.0 + 1_000.0 * distancePc / (distancePc + 10.0)).toFloat()
    }

    fun apparentPosition(
        direction: Vector3f,
        distance: Float,
        cameraPosition: Vector3f,
        parallaxGain: Float,
        out: Vector3f,
    ): Vector3f = out.set(direction)
        .mul(distance)
        .addScaledVector(cameraPosition, -parallaxGain)
        .normalize(SHELL_RADIUS)
}
```

Reject non-finite input and non-positive parallax with `require`; the catalog already filters these, so this is a programming-error guard. Normalizing onto a fixed shell preserves angular parallax while preventing stars from crossing world geometry or the near plane.

- [ ] **Step 4: Run focused/full tests and inspect the scoped diff**

Run the focused command from Step 2, then the full `:render-lwjgl:test` command from Task 2 Step 4. Expected: both PASS.

Run `git diff --check` and `git diff --stat` scoped to the two Task 3 files. Expected: no errors and at most 200 changed lines.

---

### Task 4: Independent starfield configuration

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderOptions.kt`
- Modify: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderOptionsTest.kt`
- Modify: `render-lwjgl/build.gradle.kts:54-65`

**Interfaces:**
- Consumes: existing `System.getProperty` configuration pattern.
- Produces: `StarfieldOptions` and `RenderOptions.starfield(property: (String) -> String?): StarfieldOptions`; exact property names below.

- [ ] **Step 1: Add failing option tests without weakening existing tests**

```kotlin
@Test
fun `starfield defaults are finite and independently configurable`() {
    val values = mapOf(
        "oncraft.render.stars" to "false",
        "oncraft.render.sky" to "true",
        "oncraft.render.starBrightness" to "1.4",
        "oncraft.render.starSaturation" to "0.8",
        "oncraft.render.starGlow" to "0.2",
        "oncraft.render.starParallax" to "12",
    )
    val options = RenderOptions.starfield(values::get)
    assertFalse(options.starsEnabled)
    assertTrue(options.skyEnabled)
    assertEquals(1.4f, options.brightness)
    assertEquals(0.8f, options.saturation)
    assertEquals(0.2f, options.glow)
    assertEquals(12f, options.parallaxGain)
    assertEquals(StarfieldOptions(), RenderOptions.starfield { null })
}

@Test
fun `starfield rejects non finite and out of range values`() {
    listOf("NaN", "Infinity", "-1", "3.1").forEach { raw ->
        assertFailsWith<IllegalArgumentException> {
            RenderOptions.starfield { if (it == "oncraft.render.starBrightness") raw else null }
        }
    }
    assertFailsWith<IllegalArgumentException> {
        RenderOptions.starfield { if (it == "oncraft.render.stars") "off" else null }
    }
}
```

Also test upper/lower bounds: brightness `0..3`, saturation `0..2`, glow `0..1`, parallax `0..100`.

- [ ] **Step 2: Run the focused test and verify compilation fails**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests org.oncraft.render.lwjgl.RenderOptionsTest --console=plain`
Expected: FAIL because `StarfieldOptions` and `starfield` do not exist.

- [ ] **Step 3: Implement strict bounded parsing and forward run properties**

Add the exact `StarfieldOptions` data class from Shared Contracts. Add private helpers:

```kotlin
private fun floatOption(
    property: (String) -> String?,
    name: String,
    default: Float,
    range: ClosedFloatingPointRange<Float>,
): Float {
    val raw = property(name) ?: return default
    val value = raw.toFloat()
    require(value.isFinite() && value in range) { "$name must be finite and within $range" }
    return value
}
```

`starfield` reads `stars` and `sky` with `vsyncEnabled(property(name))` semantics (`toBooleanStrict`, default true), then calls `floatOption` with the declared defaults and ranges. Do not clamp NaN or infinity into valid-looking values.

Add all six property names to the existing `listOf` in `tasks.named<JavaExec>("run")`: `oncraft.render.stars`, `oncraft.render.sky`, `oncraft.render.starBrightness`, `oncraft.render.starSaturation`, `oncraft.render.starGlow`, `oncraft.render.starParallax`. Add `**/StarfieldRenderer*` and `**/SkyDomeRenderer*` to `glOnlyClasses`; catalog, coordinates, and options remain subject to JaCoCo coverage.

- [ ] **Step 4: Run tests and inspect the three-file diff**

Run the focused command, then full `:render-lwjgl:test`. Expected: `BUILD SUCCESSFUL` after the last edit.

Run scoped `git diff --check` and `git diff --stat`. Expected: exactly the 3 declared files and at most 200 changed lines.

---

### Task 5: Standalone 3D star renderer with GL tests

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarfieldRenderer.kt`
- Create: `render-lwjgl/src/main/resources/render/star.vert`
- Create: `render-lwjgl/src/main/resources/render/star.frag`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarfieldRendererTest.kt`

**Interfaces:**
- Consumes: `StarCatalog`, `StarCoordinates`, and `StarfieldOptions`.
- Produces: exact `StarfieldRenderer.draw`/`close` API and internal `vao`, `vbo`, `program` properties.

- [ ] **Step 1: Write the failing hidden-context GL test**

Follow `LocationGlOverlayTest.withGlOverlay`: `assumeTrue(glfwInit())`, hidden 3.3 core window, `GL.createCapabilities()`, destroy window and terminate GLFW in `finally`.

```kotlin
@Test
fun `draws nonempty stars and releases resources exactly once`() = withGl {
    val catalog = catalog("hip-1,90,0,100,2,0.65")
    StarfieldRenderer(catalog).use { renderer ->
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        val matrix = Matrix4f().perspective(Math.toRadians(60.0).toFloat(), 4f / 3f, 0.1f, 2_000f)
        renderer.draw(Vector3f(), matrix, StarfieldOptions(parallaxGain = 0f))
        assertNonBackgroundPixels()
        renderer.draw(Vector3f(1f, 0f, 0f), matrix, StarfieldOptions())
        assertEquals(GL_NO_ERROR, glGetError())
        val ids = Triple(renderer.vao, renderer.vbo, renderer.program)
        renderer.close()
        assertFalse(glIsVertexArray(ids.first))
        assertFalse(glIsBuffer(ids.second))
        assertFalse(glIsProgram(ids.third))
    }
}

@Test
fun `empty catalog and disabled layer are safe no ops`() = withGl {
    StarfieldRenderer(StarCatalog.load(null) { }).use { renderer ->
        renderer.draw(Vector3f(), Matrix4f(), StarfieldOptions())
        renderer.draw(Vector3f(), Matrix4f(), StarfieldOptions(starsEnabled = false))
        assertEquals(GL_NO_ERROR, glGetError())
    }
}
```

The test helper `catalog(row)` prepends the exact CSV header. `assertNonBackgroundPixels` uses `glReadPixels` and frees its native buffer in `finally`, as in `LocationGlOverlayTest`.

- [ ] **Step 2: Run the GL test and verify compilation fails**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests org.oncraft.render.lwjgl.StarfieldRendererTest --console=plain`
Expected: FAIL because the renderer does not exist.

- [ ] **Step 3: Implement shaders and reusable point batch**

`star.vert`:

```glsl
#version 330 core
layout(location=0) in vec3 aPosition;
layout(location=1) in vec3 aColor;
layout(location=2) in float aSize;
uniform mat4 uViewProjection;
out vec3 vColor;
void main() {
    gl_Position = uViewProjection * vec4(aPosition, 1.0);
    gl_PointSize = aSize;
    vColor = aColor;
}
```

`star.frag`:

```glsl
#version 330 core
in vec3 vColor;
uniform float uGlow;
out vec4 fragColor;
void main() {
    float radius = length(gl_PointCoord - vec2(0.5)) * 2.0;
    if (radius > 1.0) discard;
    float core = smoothstep(1.0, 0.0, radius);
    float halo = pow(core, 1.0 + 3.0 * (1.0 - uGlow));
    fragColor = vec4(vColor * halo, halo);
}
```

In `StarfieldRenderer`, precompute base direction XYZ, compressed distance, RGB, and point size into a `FloatArray` once. The final VBO stride is **7 floats** (position XYZ, color RGB, size). Use one reusable direct `FloatBuffer` with capacity `stars.size * 7`, one reusable `Vector3f` scratch value, `glBufferData` on initial allocation only, and `glBufferSubData` for per-frame position/color updates. A 150,000-star catalog therefore uses 4.2 MB per upload and one draw call.

Color from B-V is deterministic: `<=0.0` blue-white `(0.70,0.82,1.0)`, `<=0.65` white `(1.0,0.96,0.90)`, `<=1.2` yellow `(1.0,0.82,0.55)`, otherwise orange-red `(1.0,0.55,0.35)`; null uses white. Apply saturation around luminance in the fragment color calculation on CPU before upload. Point size is `(8.0 / (magnitude + 2.0)).coerceIn(1.2, 5.0) * sqrt(brightness)`, clamped to 8.0; zero brightness yields no visible fragments. Reject non-finite derived values during construction.

Use `GL_POINTS`, additive blending `GL_SRC_ALPHA, GL_ONE`, depth test enabled, and `glDepthMask(false)` only around this draw. Restore `glDepthMask(true)`, disable blending, and unbind the VAO afterward. Empty/disabled draws change no GL state. Load shaders from `/render/star.vert` and `/render/star.frag`; shader errors must include the resource path and driver log, deleting any shader/program already created. `close()` is idempotent and deletes VAO, VBO, and program.

- [ ] **Step 4: Run focused/full tests and verify resource behavior**

Run the focused command, then full `:render-lwjgl:test`. Expected: PASS, non-background framebuffer, `GL_NO_ERROR`, deleted GL objects, and final `BUILD SUCCESSFUL`.

Run scoped `git diff --check` and `git diff --stat`. Expected: 4 files and at most 200 changed lines; if over budget, reduce test/helper verbosity without removing a behavior assertion.

---

### Task 6: Integrate 3D stars into the scene

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt:83-155,183-218,267-280`

**Interfaces:**
- Consumes: `StarfieldRenderer`, `StarCatalog.load`, `RenderOptions.starfield`, `OrbitCamera.position(target)`.
- Produces: stars drawn before world bodies/ships with no public `GlRenderer.draw` signature change.

- [ ] **Step 1: Establish the failing visual baseline**

Run the current client with `-Doncraft.render.stars=true -Doncraft.render.starParallax=0` and capture `sol`. Expected before integration: no new 3D star layer. Record the existing process IDs and stop only the client/server processes created for this check; do not start a second server on port 4747.

- [ ] **Step 2: Wire construction, frame order, and cleanup**

Declare the options and nullable owner beside the existing renderer fields, then assign the renderer after GL capabilities and existing overlays are created:

```kotlin
private val starfieldOptions = RenderOptions.starfield(System::getProperty)
private var starfield: StarfieldRenderer? = null
```

```kotlin
starfield = StarfieldRenderer(
    StarCatalog.load(javaClass.getResourceAsStream("/render/stars.csv")),
)
```

Inside `RenderLocationKind.SPACE`, immediately after computing `viewProjection` and before drawing bodies:

```kotlin
starfield?.draw(camera.position(target), viewProjection, starfieldOptions)
```

Add `starfield?.close()` before mesh/program/window cleanup in `close()` and at the start of the existing init `catch` block. The nullable owner lets partial construction release the star layer before the window is destroyed; shader failures are rethrown, never hidden. Facility and planet branches do not draw stars.

- [ ] **Step 3: Run full tests and live smoke**

Run full `:render-lwjgl:test`. Expected: `BUILD SUCCESSFUL`.

Restart one server and one OpenGL client before the real catalog is installed. In `sol`, verify the missing-catalog warning appears once and bodies/ships/overlays remain visible on the dark background. Save `stars-resource-missing.png` under the existing external evidence directory, not in the repository. Real-star parallax screenshots at gains 0 and 8 are mandatory in Task 7 after catalog installation.

Run scoped `git diff --check` and `git diff --stat`. Expected: only `GlRenderer.kt`, at most 200 changed lines.

---

### Task 7: Real-star catalog asset and provenance

**Files:**
- Create: `render-lwjgl/src/main/resources/render/stars.csv`
- Create: `render-lwjgl/src/main/resources/render/star-catalog-license.md`

**Interfaces:**
- Consumes: Task 1 converter and official Hipparcos `I/239` data.
- Produces: offline runtime catalog used by Task 6; verified provenance and hashes.

- [ ] **Step 1: Acquire and verify the official input outside the runtime**

Obtain `hip_main.dat` and its ReadMe from the official CDS/ESA Hipparcos `I/239` service through the managed asset workflow. Save the input outside `src/main/resources`; do not make tests download it. Confirm the fixed-width offsets against the official ReadMe before conversion. If the source cannot be reached or its usage terms cannot be recorded, stop this task and report the blocker instead of substituting generated stars.

Run: `sha256sum tools/input/hip_main.dat`
Expected: one stable SHA-256 recorded verbatim in `star-catalog-license.md`.

- [ ] **Step 2: Generate and validate the catalog**

Run:

```bash
python tools/star_catalog.py tools/input/hip_main.dat render-lwjgl/src/main/resources/render/stars.csv --limit 120000 --nearest 5000
```

Expected: exit code 0, `accepted=N rejected=M`, `1 <= N <= 120000`, and no network call.

Validate with Python CSV parsing: exact header, unique IDs, all numbers finite, RA/Dec in range, positive parallax, at least one record with empty color allowed, and no row with the wrong column count. Record output SHA-256 and accepted/rejected counts.

- [ ] **Step 3: Write provenance and run runtime tests**

`star-catalog-license.md` must name Hipparcos/I/239, the exact official input and ReadMe URLs, access date, applicable CDS/ESA usage terms URL, selected fields, quality rule `parallax/error >= 5`, selection limits, both SHA-256 values, and converter command. Do not claim Gaia data or an unverified license.

Run full `:render-lwjgl:test` and live `:render-lwjgl:run`. Expected: successful tests and real non-random catalog positions. In `sol`, capture matched views at parallax gains 0 and 8, verify fixed stars at zero and greater relative shift for nearer stars at gain 8, and save `stars-gain-0.png` and `stars-gain-8.png` externally.

Run scoped `git diff --check` and `git diff --stat`. Expected: exactly 2 declared files. Execute this as the managed asset-ingestion job defined in Global Constraints; do not route the generated CSV through `replace_text`, and do not edit any other file.

---

### Task 8: Standalone panorama and deep-sky renderer

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyDomeRenderer.kt`
- Create: `render-lwjgl/src/main/resources/render/sky.vert`
- Create: `render-lwjgl/src/main/resources/render/sky.frag`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyDomeRendererTest.kt`

**Interfaces:**
- Consumes: `StarfieldOptions`, `/render/milky-way.jpg`, `/render/deep-sky.png`, `/render/sky-credits.txt`.
- Produces: exact `SkyDomeRenderer.fromResources`, `attribution`, `draw`, and `close` API; internal `forTesting(milkyWay: ByteBuffer?, deepSky: ByteBuffer?, attribution: String)` factory using 2×2 RGBA images.

- [ ] **Step 1: Write failing hidden-context layer tests**

Use the same GLFW setup/teardown pattern as Task 5. Test a 2×2 non-black panorama and deep-sky buffer:

```kotlin
@Test
fun `panorama draws and missing optional layer does not fail`() = withGl {
    SkyDomeRenderer.forTesting(rgba(32, 32, 40), null, "Test credit").use { sky ->
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        sky.draw(Matrix4f(), StarfieldOptions())
        assertNonBackgroundPixels()
        sky.draw(Matrix4f(), StarfieldOptions(skyEnabled = false))
        assertEquals("Test credit", sky.attribution)
        assertEquals(GL_NO_ERROR, glGetError())
    }
}
```

Add a resource test capturing VAO, dynamic VBO, both texture IDs when present, and program; call `close()` twice and assert all `glIs*` checks are false. Add a missing-both-textures test that draws without error and leaves the framebuffer unchanged.

- [ ] **Step 2: Run the test and verify compilation fails**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests org.oncraft.render.lwjgl.SkyDomeRendererTest --console=plain`
Expected: FAIL because `SkyDomeRenderer` does not exist.

- [ ] **Step 3: Implement panorama and real-direction billboards**

Use an inside-facing unit sphere generated once (32 longitude × 16 latitude segments is sufficient) and one dynamic VBO for at most seven deep-sky quads. `fromResources()` decodes classpath bytes with STB Image, flips neither astronomical east/west nor vertical orientation without a screenshot check, and warns once per missing texture. Missing one texture disables only that draw path. Read `attribution` from `sky-credits.txt`; if absent use an empty string and warn.

Hardcode only astronomical metadata, not image pixels:

```kotlin
private data class AtlasCell(val column: Int, val row: Int)
private data class DeepSky(
    val id: String,
    val raDegrees: Double,
    val decDegrees: Double,
    val angularSizeDegrees: Double,
    val cell: AtlasCell,
)

private val deepSky = listOf(
    DeepSky("M31", 10.6847, 41.2690, 5.0, AtlasCell(0, 0)),
    DeepSky("M33", 23.4621, 30.6602, 3.0, AtlasCell(1, 0)),
    DeepSky("LMC", 80.8942, -69.7561, 8.0, AtlasCell(2, 0)),
    DeepSky("SMC", 13.1867, -72.8286, 5.0, AtlasCell(3, 0)),
    DeepSky("Orion", 83.8221, -5.3911, 4.0, AtlasCell(0, 1)),
    DeepSky("Carina", 161.2650, -59.8675, 4.0, AtlasCell(1, 1)),
    DeepSky("Lagoon", 270.9210, -24.3870, 3.0, AtlasCell(2, 1)),
)
```

`AtlasCell` addresses a 4-column × 2-row atlas; the final cell stays transparent. Angular sizes above are explicitly artistic enlargements. Build each billboard basis from its `StarCoordinates.direction`: tangent = normalized cross(direction, worldUp), bitangent = cross(tangent, direction); use worldUp `(0,0,1)` when the direction is nearly parallel to `(0,1,0)`. Do not allocate per frame: retain vertex/index arrays and direct upload buffers.

`sky.vert` accepts `aPosition`, `aUv`, `uViewProjection`; sphere and billboard vertices already lie in their required orientation. `sky.frag` samples `uTexture`, multiplies RGB by `uBrightness`, adjusts saturation around luminance with `uSaturation`, multiplies alpha by `uOpacity`, and discards alpha below 0.003. Panorama opacity is 0.75; sprites use 0.85. Do not add bloom post-processing in this task.

Draw panorama first, then sprites with normal alpha blending, depth test enabled, `glDepthMask(false)`, and restore depth writes/blend state afterward. Shader failures include resource path and driver log and release partial resources.

- [ ] **Step 4: Run focused/full tests and inspect the diff**

Run the focused command and full `:render-lwjgl:test`. Expected: PASS, non-black panorama, safe missing-layer behavior, no GL errors, resources deleted.

Run scoped `git diff --check` and `git diff --stat`. Expected: 4 files and at most 200 changed lines.

---

### Task 9: Integrate sky layers and visible attribution

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt:121-155,183-218,267-280`

**Interfaces:**
- Consumes: `SkyDomeRenderer.fromResources`, `StarfieldOptions`, existing `OrbitCamera.view(target)` and `projection(aspect)`.
- Produces: translation-independent sky before stars/world and visible image credit in the client window title.

- [ ] **Step 1: Establish the failing visual baseline**

Run one client in `sol` with stars enabled and sky enabled. Expected before integration: 3D stars only, no panorama or deep-sky sprites. Capture the baseline and process IDs.

- [ ] **Step 2: Wire layer order and cleanup**

Declare `private var skyDome: SkyDomeRenderer? = null` and assign `skyDome = SkyDomeRenderer.fromResources()` immediately before the Task 6 starfield assignment. In the SPACE branch, before `starfield?.draw`:

```kotlin
val skyViewProjection = Matrix4f(
    camera.projection(width[0].toFloat() / height[0]),
).mul(camera.view(target).setTranslation(0f, 0f, 0f))
skyDome?.draw(skyViewProjection, starfieldOptions)
```

Do not mutate the matrix later used for world geometry: construct the world `viewProjection` independently. In both normal close and init failure cleanup, close in reverse construction order: `starfield?.close()`, then `skyDome?.close()`, then existing resources. Apply the title only when credit exists:

```kotlin
skyDome?.attribution?.takeIf(String::isNotBlank)?.let { credit ->
    glfwSetWindowTitle(window, "OnCraft — external renderer | $credit")
}
```

The complete credit must be readable plain text supplied by the asset task, not only a technical metadata file.

- [ ] **Step 3: Run tests and live layer-order smoke**

Run full `:render-lwjgl:test`. Expected: `BUILD SUCCESSFUL`.

Run one client before licensed textures are installed and verify that only the missing sky layers disable themselves: stars, world geometry, and overlays remain operational and exactly one warning per missing texture is logged. Then run with `-Doncraft.render.sky=false`; expected: the same functional scene without texture warnings. Full panorama orientation and layer-order screenshots are mandatory in Task 10 after asset installation.

Run scoped `git diff --check` and `git diff --stat`. Expected: only `GlRenderer.kt`, at most 200 changed lines.

---

### Task 10: Licensed Milky Way and deep-sky assets

**Files:**
- Create: `render-lwjgl/src/main/resources/render/milky-way.jpg`
- Create: `render-lwjgl/src/main/resources/render/deep-sky.png`
- Create: `render-lwjgl/src/main/resources/render/sky-credits.txt`

**Interfaces:**
- Consumes: ESO `eso0932a` 360-degree panorama and licensed source imagery for the seven Task 8 objects.
- Produces: runtime textures and complete user-visible attribution.

- [ ] **Step 1: Verify source licenses and hashes**

Use ESO/S. Brunier `https://www.eso.org/public/images/eso0932a/` for the Milky Way. The verified ESO terms at `https://www.eso.org/public/outreach/copyright/` permit adaptation under CC BY 4.0 with clearly visible full credit. Record the exact downloaded original URL and SHA-256.

For each deep-sky object, acquire an official NASA/ESA/ESO source whose exact page explicitly permits game redistribution and adaptation. Record object, original page URL, file URL, author/credit, license URL, and source SHA-256 in the managed asset manifest. Stop on any unclear license; do not substitute an unlicensed image.

- [ ] **Step 2: Produce dimension-checked runtime textures**

Convert the Milky Way source to equirectangular `milky-way.jpg` with 2:1 aspect ratio, maximum 6000×3000, JPEG quality 90, sRGB. Build `deep-sky.png` as a 4×2 atlas with equal power-of-two cells, transparent unused space, premultiplication avoided, and each object centered without cropping its main structure. Preserve a dark background and dust lanes; do not paint random stars or recolor objects into rainbow palettes.

Verify dimensions, PNG alpha, JPEG readability, and SHA-256 of both outputs with Pillow in the managed asset workflow. Binary generation must not use text editing.

- [ ] **Step 3: Install credits and perform visual acceptance**

`sky-credits.txt` is one plain UTF-8 line, at most 220 characters, naming `Milky Way: ESO/S. Brunier, CC BY 4.0` plus the compact deep-sky credits. Because the window title must show the complete credit, shorten only by using the actual source consortium names; never omit a required author. If all required notices cannot fit, stop this task and obtain owner approval for a separate visible-credit UI change; do not silently accept incomplete attribution.

Run full `:render-lwjgl:test`, then one live 1920×1080 client. Verify real orientation, visible Milky Way dust, seven sprite directions, restrained saturation, readable ships/overlays, and no GL errors. Save `sky-default.png`, `sky-bright.png`, and `sky-disabled.png` externally.

Run scoped `git diff --check` and `git diff --stat`. Expected: exactly 3 declared asset files under the managed ingestion rules; no source file may change in this job.

---

### Task 11: Final visual acceptance and comparable benchmark

**Files:**
- Modify: `docs/render-acceptance.md`

**Interfaces:**
- Consumes: all prior tasks, existing `FrameBenchmark`, `GpuFrameTimer`, and render options.
- Produces: reproducible before/after measurements and final visual evidence; no renderer code changes in this task.

- [ ] **Step 1: Verify the complete automated suite and scoped working tree**

Run: `./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test :render-lwjgl:jacocoTestCoverageVerification --console=plain`
Expected: `BUILD SUCCESSFUL`, LINE >= 80%, BRANCH >= 75% for non-excluded classes. Task 4 has already excluded only the two GL-owner classes; catalog, coordinate, and option classes remain covered.

Run `git diff --check` and inspect `git status --short`. Expected: no whitespace errors, no generated build outputs, no unrelated edits introduced by this task.

- [ ] **Step 2: Capture matched before/after benchmarks**

Use one machine, one JDK, one OS/GPU driver, 1920×1080, `sol`, 30 ships, identical camera path and 60-second run. Disable VSync for both runs and stop other GPU workloads. Do not run a second server on port 4747. Record exact commands, GPU/JDK/OS, catalog count, texture dimensions, and all six starfield properties.

Measure the functional baseline in the same build with `-Doncraft.render.stars=false -Doncraft.render.sky=false`, the full candidate with both enabled, and a stars-only candidate with `-Doncraft.render.sky=false`. Use identical scene and input replay for all three. Repeat each configuration three times and report median average FPS and median p95 frame time, plus GPU average/p95 when timer samples exist; label the baseline honestly as layer-disabled rather than claiming a separate historical build.

Target: average FPS >= 60. A p95 regression > 10% requires a documented explanation and a separately reviewed optimization, or an explicit owner decision; do not hide it by changing scene, resolution, duration, ship count, or VSync.

- [ ] **Step 3: Complete visual controls and acceptance record**

In the live scene verify rotation and zoom, parallax at gains 0, 8, and 30, independent stars/sky toggles, brightness 0 and 1.4, saturation 0.8 and 1.4, and glow 0.2 and 0.6. Confirm no flicker, NaN-driven disappearance, sky depth writes, invisible ships, overlay obstruction, GLFW/OpenGL errors, or server/game-state changes.

Save externally: matched baseline/candidate screenshots, brightest-Milky-Way view, parallax pair, and benchmark logs. Append to `docs/render-acceptance.md` the test command/result, environment, three-run metrics for baseline/candidate/no-sky, visual checklist, option values, credit verification, evidence paths, and any owner-approved performance exception.

Run scoped `git diff --check -- docs/render-acceptance.md && git diff --stat -- docs/render-acceptance.md`
Expected: one documentation file, at most 200 changed lines, all conclusions supported by fresh test/benchmark output.

---

## Completion Gate

The visual starfield is complete only when Tasks 1–11 are accepted, full `:render-lwjgl:test` passes after the final edit, licensed assets and visible credits are installed, live scene evidence is saved, performance is documented, and brightness/saturation/parallax can be changed without code edits. A real navigable map of nearby systems remains a separate project requiring its own specification.
