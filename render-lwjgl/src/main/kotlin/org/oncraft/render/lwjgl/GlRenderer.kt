package org.oncraft.render.lwjgl

import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f
import org.lwjgl.glfw.GLFWErrorCallback
import org.lwjgl.opengl.GL
import org.lwjgl.system.MemoryStack
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot
import java.io.Closeable
import org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MAJOR
import org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MINOR
import org.lwjgl.glfw.GLFW.GLFW_FALSE
import org.lwjgl.glfw.GLFW.GLFW_OPENGL_CORE_PROFILE
import org.lwjgl.glfw.GLFW.GLFW_OPENGL_FORWARD_COMPAT
import org.lwjgl.glfw.GLFW.GLFW_OPENGL_PROFILE
import org.lwjgl.glfw.GLFW.GLFW_RESIZABLE
import org.lwjgl.glfw.GLFW.GLFW_TRUE
import org.lwjgl.glfw.GLFW.GLFW_VISIBLE
import org.lwjgl.glfw.GLFW.glfwCreateWindow
import org.lwjgl.glfw.GLFW.glfwDefaultWindowHints
import org.lwjgl.glfw.GLFW.glfwDestroyWindow
import org.lwjgl.glfw.Callbacks.glfwFreeCallbacks
import org.lwjgl.glfw.GLFW.glfwGetFramebufferSize
import org.lwjgl.glfw.GLFW.glfwGetWindowSize
import org.lwjgl.glfw.GLFW.glfwInit
import org.lwjgl.glfw.GLFW.glfwMakeContextCurrent
import org.lwjgl.glfw.GLFW.glfwPollEvents
import org.lwjgl.glfw.GLFW.glfwSetWindowShouldClose
import org.lwjgl.glfw.GLFW.glfwShowWindow
import org.lwjgl.glfw.GLFW.glfwSwapBuffers
import org.lwjgl.glfw.GLFW.glfwSwapInterval
import org.lwjgl.glfw.GLFW.glfwTerminate
import org.lwjgl.glfw.GLFW.glfwWindowHint
import org.lwjgl.glfw.GLFW.glfwWindowShouldClose
import org.lwjgl.opengl.GL33C.GL_COLOR_BUFFER_BIT
import org.lwjgl.opengl.GL33C.GL_COMPILE_STATUS
import org.lwjgl.opengl.GL33C.GL_DEPTH_BUFFER_BIT
import org.lwjgl.opengl.GL33C.GL_DEPTH_TEST
import org.lwjgl.opengl.GL33C.GL_ELEMENT_ARRAY_BUFFER
import org.lwjgl.opengl.GL33C.GL_FALSE
import org.lwjgl.opengl.GL33C.GL_FLOAT
import org.lwjgl.opengl.GL33C.GL_FRAGMENT_SHADER
import org.lwjgl.opengl.GL33C.GL_RENDERER
import org.lwjgl.opengl.GL33C.GL_VERSION
import org.lwjgl.opengl.GL33C.glGetString
import org.lwjgl.opengl.GL33C.GL_LINK_STATUS
import org.lwjgl.opengl.GL33C.GL_STATIC_DRAW
import org.lwjgl.opengl.GL33C.GL_TRIANGLES
import org.lwjgl.opengl.GL33C.GL_UNSIGNED_INT
import org.lwjgl.opengl.GL33C.GL_VERTEX_SHADER
import org.lwjgl.opengl.GL33C.glAttachShader
import org.lwjgl.opengl.GL33C.glBindBuffer
import org.lwjgl.opengl.GL33C.glBindVertexArray
import org.lwjgl.opengl.GL33C.glBufferData
import org.lwjgl.opengl.GL33C.glClear
import org.lwjgl.opengl.GL33C.glClearColor
import org.lwjgl.opengl.GL33C.glCompileShader
import org.lwjgl.opengl.GL33C.glCreateProgram
import org.lwjgl.opengl.GL33C.glCreateShader
import org.lwjgl.opengl.GL33C.glDeleteBuffers
import org.lwjgl.opengl.GL33C.glDeleteProgram
import org.lwjgl.opengl.GL33C.glDeleteShader
import org.lwjgl.opengl.GL33C.glDeleteVertexArrays
import org.lwjgl.opengl.GL33C.glDrawElements
import org.lwjgl.opengl.GL33C.glEnable
import org.lwjgl.opengl.GL33C.glEnableVertexAttribArray
import org.lwjgl.opengl.GL33C.glGenBuffers
import org.lwjgl.opengl.GL33C.glGenVertexArrays
import org.lwjgl.opengl.GL33C.glGetProgramInfoLog
import org.lwjgl.opengl.GL33C.glGetProgrami
import org.lwjgl.opengl.GL33C.glGetShaderInfoLog
import org.lwjgl.opengl.GL33C.glGetShaderi
import org.lwjgl.opengl.GL33C.glGetUniformLocation
import org.lwjgl.opengl.GL33C.glLinkProgram
import org.lwjgl.opengl.GL33C.glShaderSource
import org.lwjgl.opengl.GL33C.glUniform3f
import org.lwjgl.opengl.GL33C.glUniformMatrix3fv
import org.lwjgl.opengl.GL33C.glUniformMatrix4fv
import org.lwjgl.opengl.GL33C.glUseProgram
import org.lwjgl.opengl.GL33C.glVertexAttribPointer
import org.lwjgl.opengl.GL33C.glViewport

/** OpenGL owner. Construct and call every method from the GLFW render thread only. */
class GlRenderer(width: Int, height: Int) : Closeable {
    val window: Long

    private val program: Int
    private val shipProgram: Int
    private val instancedCube: InstancedMesh
    private val sphere: GpuMesh
    private val combatOverlay: CombatGlOverlay
    private val locationOverlay: LocationGlOverlay
    private val interactionOverlay: InteractionGlOverlay
    private val modelLocation: Int
    private val normalMatrixLocation: Int
    private val mvpLocation: Int
    private val colorLocation: Int
    private val lightDirectionLocation: Int
    private val shipViewProjectionLocation: Int
    private val shipLightDirectionLocation: Int
    private val skyOptions = RenderOptions.sky(System::getProperty)
    private var skyDome: SkyDomeRenderer? = null
    private var texturedModels: TexturedModelRenderer? = null
    private val earthOptions = RenderOptions.earth(System::getProperty)
    private var clouds: VolumetricCloudRenderer? = null
    private var cloudInitializationFailed = false
    private var captureFrame = 0
    private var captureWritten = false
    private var previousCaptureTime = 0L
    private val captureFrameTimes = mutableListOf<Long>()
    private var frameBenchmark: FrameBenchmark? = null
    private var gpuFrameTimer: GpuFrameTimer? = null
    private var lastFrameStats = RenderFrameStats()
    private var closed = false

    init {
        val errorCallback = GLFWErrorCallback.createPrint(System.err).set()
        check(glfwInit()) { "Unable to initialize GLFW" }
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_TRUE)
        glfwWindowHint(GLFW_RESIZABLE, GLFW_TRUE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE)
        window = glfwCreateWindow(width, height, "OnCraft — external renderer", 0L, 0L)
        if (window == 0L) {
            glfwTerminate()
            errorCallback.free()
            error("Unable to create GLFW window")
        }
        try {
            glfwMakeContextCurrent(window)
            val vsync = RenderOptions.vsyncEnabled(System.getProperty("oncraft.render.vsync"))
            glfwSwapInterval(if (vsync) 1 else 0)
            GL.createCapabilities()
            if (System.getProperty("oncraft.render.benchmark").toBoolean()) {
                val framebufferWidth = IntArray(1)
                val framebufferHeight = IntArray(1)
                val windowWidth = IntArray(1)
                val windowHeight = IntArray(1)
                glfwGetFramebufferSize(window, framebufferWidth, framebufferHeight)
                glfwGetWindowSize(window, windowWidth, windowHeight)
                frameBenchmark = FrameBenchmark(
                    p95LimitNanos = RenderOptions.p95LimitNanos(
                        System.getProperty("oncraft.render.maxP95Ms"),
                    ),
                    meta = BenchmarkReportMeta(
                        backend = "opengl33",
                        scene = System.getProperty("oncraft.render.scene")
                            ?: System.getProperty("oncraft.render.stress")?.let { "stress-$it" }
                            ?: "live-bridge",
                        seed = System.getProperty("oncraft.render.seed")?.toLongOrNull() ?: 0L,
                        commit = System.getProperty("oncraft.render.commit") ?: "unknown",
                        gpu = glGetString(GL_RENDERER) ?: "unknown",
                        driver = glGetString(GL_VERSION),
                        vsync = vsync,
                        presentMode = if (vsync) "fifo" else "immediate",
                        clientWidth = windowWidth[0],
                        clientHeight = windowHeight[0],
                        renderWidth = framebufferWidth[0],
                        renderHeight = framebufferHeight[0],
                    ),
                )
                gpuFrameTimer = GpuFrameTimer(LwjglGpuTimerQueries())
            }
            glEnable(GL_DEPTH_TEST)
            program = createProgram("render/basic.vert")
            shipProgram = createProgram("render/instanced.vert")
            instancedCube = InstancedMesh(Mesh.ship())
            sphere = GpuMesh(Mesh.sphere())
            combatOverlay = CombatGlOverlay()
            locationOverlay = LocationGlOverlay()
            interactionOverlay = InteractionGlOverlay()
            texturedModels = TexturedModelRenderer()
            skyDome = SkyDomeRenderer.fromResources(skyOptions)
            modelLocation = uniformLocation(program, "uModel")
            normalMatrixLocation = uniformLocation(program, "uNormalMatrix")
            mvpLocation = uniformLocation(program, "uMvp")
            colorLocation = uniformLocation(program, "uColor")
            lightDirectionLocation = uniformLocation(program, "uLightDirection")
            shipViewProjectionLocation = uniformLocation(shipProgram, "uViewProjection")
            shipLightDirectionLocation = uniformLocation(shipProgram, "uLightDirection")
            glfwShowWindow(window)
        } catch (failure: Throwable) {
            skyDome?.close()
            clouds?.close()
            texturedModels?.close()
            glfwFreeCallbacks(window)
            glfwDestroyWindow(window)
            glfwTerminate()
            errorCallback.free()
            throw failure
        }
    }

    fun shouldClose(): Boolean = glfwWindowShouldClose(window) || frameBenchmark?.isComplete == true || captureWritten

    fun pollEvents() = glfwPollEvents()

    fun draw(
        snapshot: RenderSnapshot?,
        camera: OrbitCamera,
        combatModel: CombatPresentation?,
        interactionModel: InteractionGlModel? = null,
        palette: UiPalette = UiPalette.DARK,
    ): InteractionLayout? {
        var interactionLayout: InteractionLayout? = null
        var frameStats = RenderFrameStats(
            candidates = snapshot?.let { it.ships.size + it.bodies.size } ?: 0,
        )
        fun record(stats: RenderFrameStats) {
            frameStats = frameStats.copy(
                drawnInstances = frameStats.drawnInstances + stats.drawnInstances,
                drawnTriangles = frameStats.drawnTriangles + stats.drawnTriangles,
                drawSubmissions = frameStats.drawSubmissions + stats.drawSubmissions,
            )
        }
        val width = IntArray(1)
        val height = IntArray(1)
        val windowWidth = IntArray(1)
        val windowHeight = IntArray(1)
        glfwGetFramebufferSize(window, width, height)
        glfwGetWindowSize(window, windowWidth, windowHeight)
        glViewport(0, 0, width[0], height[0])
        if (snapshot?.location?.kind == RenderLocationKind.FACILITY) {
            glClearColor(0.003f, 0.004f, 0.008f, 1f)
        } else {
            glClearColor(0.015f, 0.025f, 0.055f, 1f)
        }
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)

        gpuFrameTimer?.beginFrame()
        if (earthOptions.preview && width[0] > 0 && height[0] > 0) {
            drawEarthPreview(width[0], height[0])
        } else if (snapshot != null && width[0] > 0 && height[0] > 0) {
            val target = snapshot.ships.firstOrNull { it.player }
                ?.let { Vector3f(it.position.x / SceneGeometry.WORLD_SCALE, 0f, -it.position.y / SceneGeometry.WORLD_SCALE) }
                ?: Vector3f()
            val view = camera.view(target)
            val projection = camera.projection(width[0].toFloat() / height[0])
            val viewProjection = Matrix4f(projection).mul(view)
            glUseProgram(program)
            glUniform3f(lightDirectionLocation, -0.45f, -1f, -0.3f)

            when (snapshot.location.kind) {
                RenderLocationKind.SPACE -> {
                    skyDome?.draw(view, projection, skyOptions, snapshot.tick)
                    snapshot.bodies.forEach { body ->
                        val radius = (body.radius / SceneGeometry.WORLD_SCALE).coerceAtLeast(0.15f)
                        val color = when (body.kind) {
                            RenderBodyKind.PLANET -> Vector3f(0.35f, 0.58f, 0.85f)
                            RenderBodyKind.MOON -> Vector3f(0.55f, 0.55f, 0.62f)
                            RenderBodyKind.STATION -> Vector3f(0.65f, 0.68f, 0.72f)
                        }
                        val transform = MeshTransform.of(
                            translation = Vector3f(
                                body.position.x / SceneGeometry.WORLD_SCALE,
                                0f,
                                -body.position.y / SceneGeometry.WORLD_SCALE,
                            ),
                            yawRadians = 0f,
                            scale = Vector3f(radius),
                        )
                        val imported = texturedModels?.draw(
                            body.modelId,
                            transform,
                            viewProjection,
                            Vector3f(-0.45f, -1f, -0.3f),
                        ) == true
                        if (imported && body.modelId == "habitable") {
                            drawVolumetricClouds(
                                transform,
                                camera.position(target),
                                view,
                                projection,
                                Vector3f(-0.45f, -1f, -0.3f),
                                snapshot.tick,
                                width[0],
                                height[0],
                            )
                        }
                        if (imported) {
                            texturedModels?.lastDrawStats?.let(::record)
                        } else {
                            glUseProgram(program)
                            drawMesh(sphere, transform, viewProjection, color)
                            record(RenderFrameStats(
                                drawnInstances = 1,
                                drawnTriangles = sphere.triangleCount.toLong(),
                                drawSubmissions = 1,
                            ))
                        }
                    }
                    glUseProgram(shipProgram)
                    setMatrix(shipViewProjectionLocation, viewProjection)
                    glUniform3f(shipLightDirectionLocation, -0.45f, -1f, -0.3f)
                    record(instancedCube.draw(ShipInstanceBatch.build(snapshot.ships)))
                    combatModel?.let { combatOverlay.draw(it, camera, target, width[0], height[0]) }
                }
                RenderLocationKind.PLANET -> {
                    snapshot.bodies.firstOrNull { it.id == snapshot.location.planetId }?.let { body ->
                        val radius = (body.radius / SceneGeometry.WORLD_SCALE).coerceAtLeast(0.15f) * 4f
                        val color = when (body.kind) {
                            RenderBodyKind.PLANET -> Vector3f(0.35f, 0.58f, 0.85f)
                            RenderBodyKind.MOON -> Vector3f(0.55f, 0.55f, 0.62f)
                            RenderBodyKind.STATION -> Vector3f(0.65f, 0.68f, 0.72f)
                        }
                        val transform = MeshTransform.of(
                            translation = Vector3f(
                                body.position.x / SceneGeometry.WORLD_SCALE,
                                0f,
                                -body.position.y / SceneGeometry.WORLD_SCALE,
                            ),
                            yawRadians = 0f,
                            scale = Vector3f(radius),
                        )
                        val imported = texturedModels?.draw(
                            body.modelId,
                            transform,
                            viewProjection,
                            Vector3f(-0.45f, -1f, -0.3f),
                        ) == true
                        if (imported && body.modelId == "habitable") {
                            drawVolumetricClouds(
                                transform,
                                camera.position(target),
                                view,
                                projection,
                                Vector3f(-0.45f, -1f, -0.3f),
                                snapshot.tick,
                                width[0],
                                height[0],
                            )
                        }
                        if (imported) {
                            texturedModels?.lastDrawStats?.let(::record)
                        } else {
                            glUseProgram(program)
                            drawMesh(sphere, transform, viewProjection, color)
                            record(RenderFrameStats(
                                drawnInstances = 1,
                                drawnTriangles = sphere.triangleCount.toLong(),
                                drawSubmissions = 1,
                            ))
                        }
                    }
                }
                RenderLocationKind.FACILITY -> Unit
            }
            locationOverlay.draw(LocationPresentation(snapshot), width[0], height[0])
            if (interactionModel != null) {
                interactionLayout = interactionOverlay.draw(
                    interactionModel,
                    palette,
                    width[0],
                    height[0],
                    windowWidth[0],
                    windowHeight[0],
                )
            }
        }
        recordEarthCapture(
            width[0],
            height[0],
            EarthCapture.shouldRecord(earthOptions.preview, snapshot != null),
        )
        val gpuTimesNanos = gpuFrameTimer?.let { timer ->
            timer.endFrame()
            timer.poll()
        }.orEmpty()
        glfwSwapBuffers(window)
        lastFrameStats = frameStats
        frameBenchmark?.record(
            System.nanoTime(),
            ships = snapshot?.ships?.size ?: 0,
            bodies = snapshot?.bodies?.size ?: 0,
            gpuTimesNanos = gpuTimesNanos,
            stats = lastFrameStats,
        )
        return interactionLayout
    }

    override fun close() {
        if (closed) return
        closed = true
        skyDome?.close()
        clouds?.close()
        texturedModels?.close()
        interactionOverlay.close()
        locationOverlay.close()
        combatOverlay.close()
        gpuFrameTimer?.close()
        instancedCube.close()
        sphere.close()
        glDeleteProgram(shipProgram)
        glDeleteProgram(program)
        glfwFreeCallbacks(window)
        glfwDestroyWindow(window)
        glfwTerminate()
        org.lwjgl.glfw.GLFW.glfwSetErrorCallback(null)?.free()
    }

    private fun drawEarthPreview(width: Int, height: Int) {
        val cameraPosition = Vector3f(0f, 0.8f, 6f)
        val view = Matrix4f().lookAt(cameraPosition, Vector3f(), Vector3f(0f, 1f, 0f))
        val projection = Matrix4f().perspective(org.joml.Math.toRadians(45f), width.toFloat() / height, 0.05f, 100f)
        val viewProjection = Matrix4f(projection).mul(view)
        val transform = MeshTransform.of(Vector3f(), 0f, Vector3f(2f))
        val lightDirection = when (earthOptions.sun) {
            "terminator" -> Vector3f(-1f, -0.08f, 0f).normalize()
            "night" -> Vector3f(0.25f, 0.35f, 1f).normalize()
            else -> Vector3f(-0.25f, -0.35f, -1f).normalize()
        }
        val imported = texturedModels?.draw("habitable", transform, viewProjection, lightDirection) == true
        if (imported) {
            drawVolumetricClouds(transform, cameraPosition, view, projection, lightDirection,
                captureFrame.toLong(), width, height)
        } else {
            glUseProgram(program)
            drawMesh(sphere, transform, viewProjection, Vector3f(0.35f, 0.58f, 0.85f))
        }
    }

    private fun drawVolumetricClouds(
        transform: MeshTransform,
        cameraPosition: Vector3f,
        view: Matrix4f,
        projection: Matrix4f,
        lightDirection: Vector3f,
        tick: Long,
        width: Int,
        height: Int,
    ) {
        if (cloudInitializationFailed) return
        try {
            val renderer = clouds ?: VolumetricCloudRenderer().also { clouds = it }
            renderer.resize(width, height)
            renderer.draw(cameraPosition, view, projection, transform, lightDirection, tick, earthOptions.cloudQuality)
        } catch (failure: Throwable) {
            cloudInitializationFailed = true
            clouds?.close()
            clouds = null
            System.err.println("Volumetric clouds disabled: ${failure.message}")
        }
    }

    private fun recordEarthCapture(width: Int, height: Int, sceneAvailable: Boolean) {
        val output = earthOptions.capture ?: return
        if (captureWritten || width <= 0 || height <= 0) return
        if (!sceneAvailable) return
        val now = System.nanoTime()
        if (previousCaptureTime != 0L && captureFrame >= 60) {
            captureFrameTimes += now - previousCaptureTime
        }
        previousCaptureTime = now
        captureFrame++
        if (captureFrame >= 180) {
            EarthCapture.write(java.nio.file.Path.of(output), width, height, captureFrameTimes, captureFrame)
            captureWritten = true
        }
    }

    private fun createProgram(vertexShaderPath: String): Int {
        val vertex = compileShader(GL_VERTEX_SHADER, resourceText(vertexShaderPath))
        val fragment = compileShader(GL_FRAGMENT_SHADER, resourceText("render/basic.frag"))
        val linked = glCreateProgram()
        glAttachShader(linked, vertex)
        glAttachShader(linked, fragment)
        glLinkProgram(linked)
        val linkLog = glGetProgramInfoLog(linked)
        glDeleteShader(vertex)
        glDeleteShader(fragment)
        check(glGetProgrami(linked, GL_LINK_STATUS) != GL_FALSE) {
            glDeleteProgram(linked)
            "Unable to link render shaders: $linkLog"
        }
        return linked
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = glCreateShader(type)
        glShaderSource(shader, source)
        glCompileShader(shader)
        val log = glGetShaderInfoLog(shader)
        check(glGetShaderi(shader, GL_COMPILE_STATUS) != GL_FALSE) {
            glDeleteShader(shader)
            "Unable to compile render shader: $log"
        }
        return shader
    }

    private fun resourceText(path: String): String =
        requireNotNull(GlRenderer::class.java.classLoader.getResourceAsStream(path)) {
            "Missing render resource: $path"
        }.bufferedReader().use { it.readText() }

    private fun uniformLocation(programId: Int, name: String): Int {
        val location = glGetUniformLocation(programId, name)
        check(location >= 0) { "Missing shader uniform: $name" }
        return location
    }

    private fun setMatrix(location: Int, matrix: Matrix4f) {
        MemoryStack.stackPush().use { stack ->
            glUniformMatrix4fv(location, false, matrix.get(stack.mallocFloat(16)))
        }
    }

    private fun setNormal(location: Int, matrix: Matrix3f) {
        MemoryStack.stackPush().use { stack ->
            glUniformMatrix3fv(location, false, matrix.get(stack.mallocFloat(9)))
        }
    }

    private fun drawMesh(mesh: GpuMesh, transform: MeshTransform, viewProjection: Matrix4f, color: Vector3f) {
        setMatrix(modelLocation, transform.model)
        setMatrix(mvpLocation, transform.mvp(viewProjection))
        setNormal(normalMatrixLocation, transform.normal)
        glUniform3f(colorLocation, color.x, color.y, color.z)
        mesh.draw()
    }

    private class GpuMesh(mesh: Mesh) : Closeable {
        private val vao = glGenVertexArrays()
        private val vbo = glGenBuffers()
        private val ebo = glGenBuffers()
        private val indexCount = mesh.indices.size
        val triangleCount: Int = indexCount / 3

        init {
            glBindVertexArray(vao)
            MemoryStack.stackPush().use { stack ->
                val vertices = stack.mallocFloat(mesh.vertices.size).put(mesh.vertices).flip()
                glBindBuffer(GL_ARRAY_BUFFER, vbo)
                glBufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW)
                val indices = stack.mallocInt(mesh.indices.size).put(mesh.indices).flip()
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo)
                glBufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW)
            }
            glVertexAttribPointer(0, 3, GL_FLOAT, false, 6 * Float.SIZE_BYTES, 0L)
            glEnableVertexAttribArray(0)
            glVertexAttribPointer(1, 3, GL_FLOAT, false, 6 * Float.SIZE_BYTES, 3L * Float.SIZE_BYTES)
            glEnableVertexAttribArray(1)
            glBindVertexArray(0)
        }

        fun draw() {
            glBindVertexArray(vao)
            glDrawElements(GL_TRIANGLES, indexCount, GL_UNSIGNED_INT, 0L)
        }

        override fun close() {
            glDeleteBuffers(vbo)
            glDeleteBuffers(ebo)
            glDeleteVertexArrays(vao)
        }
    }

    private companion object {
        const val GL_ARRAY_BUFFER = 0x8892
    }
}
