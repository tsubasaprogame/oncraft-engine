package org.oncraft.animation.format

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.util.DefaultIndenter
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.animation.AnimationClip
import org.oncraft.animation.AnimationCondition
import org.oncraft.animation.AnimationParameter
import org.oncraft.animation.AnimationParameterSet
import org.oncraft.animation.AnimationParameterType
import org.oncraft.animation.AnimationParameterValue
import org.oncraft.animation.AnimationState
import org.oncraft.animation.AnimationStateMachine
import org.oncraft.animation.AnimationTransition
import org.oncraft.animation.Bone
import org.oncraft.animation.BoneChannel
import org.oncraft.animation.NumericComparison
import org.oncraft.animation.Quat
import org.oncraft.animation.QuatKey
import org.oncraft.animation.Skeleton
import org.oncraft.animation.Transform
import org.oncraft.animation.Vec3
import org.oncraft.animation.VectorKey

/**
 * Reads and writes the versioned animation JSON format.
 *
 * Canonical output has a fixed field order, indented JSON, channels sorted by bone index and keys
 * sorted by time. Skeleton bones keep their input order because `parentIndex` indexes that order.
 * Quaternions are written exactly as the core stores them; this module does **not** normalise
 * values on write or read.
 *
 * Reading constructs the normal [Skeleton] and [AnimationClip] types, so core validation (duplicate
 * bone names, parent range, cycles, root count, strictly increasing key times, duration bounds,
 * finite numbers) still applies. Format-level failures throw [AnimationFormatException]; failures
 * reported by the core surface as [org.oncraft.animation.AnimationException].
 *
 * Unknown JSON fields are ignored, which keeps additive evolution safe. Missing required fields are
 * rejected.
 */
object AnimationJson {
    /** Document id used by [writeSkeleton] when the caller does not supply one. */
    const val DEFAULT_SKELETON_ID: String = "skeleton"

    /** Document name used by [writeStateMachine] when the caller does not supply one. */
    const val DEFAULT_STATE_MACHINE_NAME: String = "stateMachine"

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .setSerializationInclusion(JsonInclude.Include.ALWAYS)
        .enable(SerializationFeature.INDENT_OUTPUT)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .setDefaultPrettyPrinter(canonicalPrettyPrinter())

    /**
     * Jackson defaults to the platform line separator, which would make "canonical" output differ
     * between Windows and Unix checkouts. Pin the object indenter to `\n`; arrays keep Jackson's
     * inline fixed-space indenter, so the canonical layout is stable everywhere.
     */
    private fun canonicalPrettyPrinter(): DefaultPrettyPrinter =
        DefaultPrettyPrinter().apply {
            indentObjectsWith(DefaultIndenter("  ", "\n"))
        }

    /**
     * Serializes [skeleton] as a canonical v1 skeleton document.
     *
     * [id] and [name] are document metadata only; [Skeleton] has no runtime identity. Both must be
     * non-blank. Bones are written in input order.
     */
    fun writeSkeleton(
        skeleton: Skeleton,
        id: String = DEFAULT_SKELETON_ID,
        name: String = id,
    ): String {
        if (id.isBlank()) {
            throw AnimationFormatException("Skeleton document id must not be blank")
        }
        if (name.isBlank()) {
            throw AnimationFormatException("Skeleton document name must not be blank")
        }
        return encode(skeleton.toDocument(id, name))
    }

    /**
     * Parses a v1 skeleton document and constructs a validated [Skeleton].
     *
     * @throws AnimationFormatException for malformed JSON, an unsupported schema version or units,
     *   missing required fields, non-finite numbers, or blank document identity.
     * @throws org.oncraft.animation.AnimationException when the core rejects the skeleton itself.
     */
    fun readSkeleton(json: String): Skeleton {
        val root = parseObject(json, "Skeleton")
        validateVersion(root.requiredInt("schemaVersion", "Skeleton document"))
        val document = parseSkeletonDocument(root)
        validateUnits(document.units, "Skeleton document")
        return document.toSkeleton()
    }

    /**
     * Serializes [clip] as a canonical v1 clip document.
     *
     * When [skeleton] is supplied, the clip is validated against it first so a document can never
     * reference a bone that does not exist.
     */
    fun writeClip(clip: AnimationClip, skeleton: Skeleton? = null): String {
        skeleton?.let { clip.validateFor(it) }
        return encode(clip.toDocument())
    }

    /**
     * Parses a v1 clip document and constructs a validated [AnimationClip].
     *
     * A clip document does not embed a skeleton. Supply [skeleton] to reject unknown bone indices;
     * without it, indices are only checked to be non-negative, as the core itself does.
     *
     * @throws AnimationFormatException for malformed JSON, an unsupported schema version or units,
     *   missing required fields, non-finite numbers, duplicate channels or a blank clip name.
     * @throws org.oncraft.animation.AnimationException when the core rejects the clip or, with
     *   [skeleton], when a channel references an unknown bone.
     */
    fun readClip(json: String, skeleton: Skeleton? = null): AnimationClip {
        val root = parseObject(json, "Animation clip")
        validateVersion(root.requiredInt("schemaVersion", "Animation clip document"))
        val document = parseClipDocument(root)
        validateUnits(document.units, "Animation clip document")
        val clip = document.toClip()
        skeleton?.let { clip.validateFor(it) }
        return clip
    }

    /**
     * Serializes [machine] as a canonical v1 state-machine document.
     *
     * States reference their clips by [AnimationClip.name]; clip channels and the skeleton are not
     * embedded. [name] is document metadata and must be non-blank. Transition order and parameter
     * declaration order are preserved because both affect deterministic evaluation.
     */
    fun writeStateMachine(
        machine: AnimationStateMachine,
        name: String = DEFAULT_STATE_MACHINE_NAME,
    ): String {
        if (name.isBlank()) {
            throw AnimationFormatException("Animation state machine document name must not be blank")
        }
        return encode(machine.toStateMachineDocument(name))
    }

    /**
     * Parses a v1 state-machine document and constructs a validated [AnimationStateMachine].
     *
     * [clips] resolves every state's clip name; a state that references a missing clip is a
     * format-level error. The core constructs the machine with [skeleton], so it still validates
     * state names, clip/skeleton compatibility, transitions and parameters.
     *
     * @throws AnimationFormatException for malformed JSON, an unsupported schema version or units,
     *   missing required fields, non-finite numbers, invalid enum values, a blank document name or
     *   an unknown clip reference.
     * @throws org.oncraft.animation.AnimationException when the core rejects the machine itself.
     */
    fun readStateMachine(
        json: String,
        skeleton: Skeleton,
        clips: Map<String, AnimationClip>,
    ): AnimationStateMachine {
        val root = parseObject(json, "Animation state machine")
        validateVersion(root.requiredInt("schemaVersion", "Animation state machine document"))
        val document = parseStateMachineDocument(root)
        validateUnits(document.units, "Animation state machine document")
        return document.toStateMachine(skeleton, clips)
    }

    private fun encode(document: Any): String = try {
        mapper.writeValueAsString(document)
    } catch (e: JsonProcessingException) {
        throw AnimationFormatException("Animation JSON write failed: ${e.originalMessage}", e)
    }

    private fun parseObject(json: String, kind: String): ObjectNode {
        if (json.isBlank()) {
            throw AnimationFormatException("$kind JSON is empty")
        }
        val tree = try {
            mapper.readTree(json)
        } catch (e: JsonProcessingException) {
            throw AnimationFormatException("$kind JSON is invalid: ${e.originalMessage}", e)
        }
        if (tree !is ObjectNode) {
            throw AnimationFormatException("$kind JSON root must be an object")
        }
        return tree
    }

    private fun validateVersion(version: Int) {
        if (version != AnimationFormat.CURRENT_VERSION) {
            throw AnimationFormatException(
                "Unsupported animation schema version $version " +
                    "(supported: ${AnimationFormat.CURRENT_VERSION})",
            )
        }
    }

    private fun validateUnits(units: AnimationUnits, context: String) {
        if (units != AnimationUnits.CANONICAL) {
            throw AnimationFormatException(
                "$context declares unsupported units: " +
                    "length='${units.length}', time='${units.time}', angle='${units.angle}' " +
                    "(supported: '${AnimationUnits.LENGTH}', '${AnimationUnits.TIME}', " +
                    "'${AnimationUnits.ANGLE}')",
            )
        }
    }

    private fun parseSkeletonDocument(root: ObjectNode): SkeletonDocument {
        val context = "Skeleton document"
        return SkeletonDocument(
            schemaVersion = root.requiredInt("schemaVersion", context),
            id = root.requiredText("id", context),
            name = root.requiredText("name", context),
            units = parseUnits(root.requiredObject("units", context), "$context units"),
            allowMultipleRoots = root.requiredBoolean("allowMultipleRoots", context),
            bones = root.requiredArray("bones", context).mapIndexed { index, node ->
                parseBone(node, index)
            },
        )
    }

    private fun parseBone(node: JsonNode, index: Int): BoneDocument {
        val context = "Skeleton bone[$index]"
        val objectNode = node.requireObject(context)
        return BoneDocument(
            name = objectNode.requiredText("name", context),
            parentIndex = objectNode.requiredInt("parentIndex", context),
            bindPose = parseTransform(
                objectNode.requiredNode("bindPose", context),
                "$context.bindPose",
            ),
        )
    }

    private fun parseTransform(node: JsonNode, context: String): TransformDocument {
        val objectNode = node.requireObject(context)
        return TransformDocument(
            translation = parseVector3(
                objectNode.requiredNode("translation", context),
                "$context.translation",
            ),
            rotation = parseQuaternion(
                objectNode.requiredNode("rotation", context),
                "$context.rotation",
            ),
            scale = parseVector3(objectNode.requiredNode("scale", context), "$context.scale"),
        )
    }

    private fun parseVector3(node: JsonNode, context: String): Vector3Document {
        val objectNode = node.requireObject(context)
        return Vector3Document(
            x = objectNode.requiredFiniteFloat("x", context),
            y = objectNode.requiredFiniteFloat("y", context),
            z = objectNode.requiredFiniteFloat("z", context),
        )
    }

    private fun parseQuaternion(node: JsonNode, context: String): QuaternionDocument {
        val objectNode = node.requireObject(context)
        return QuaternionDocument(
            x = objectNode.requiredFiniteFloat("x", context),
            y = objectNode.requiredFiniteFloat("y", context),
            z = objectNode.requiredFiniteFloat("z", context),
            w = objectNode.requiredFiniteFloat("w", context),
        )
    }

    private fun parseUnits(node: JsonNode, context: String): AnimationUnits {
        val objectNode = node.requireObject(context)
        return AnimationUnits(
            length = objectNode.requiredText("length", context),
            time = objectNode.requiredText("time", context),
            angle = objectNode.requiredText("angle", context),
        )
    }

    private fun parseClipDocument(root: ObjectNode): AnimationClipDocument {
        val context = "Animation clip document"
        return AnimationClipDocument(
            schemaVersion = root.requiredInt("schemaVersion", context),
            name = root.requiredText("name", context),
            durationSeconds = root.requiredFiniteFloat("durationSeconds", context),
            units = parseUnits(root.requiredObject("units", context), "$context units"),
            channels = root.requiredArray("channels", context).mapIndexed { index, node ->
                parseChannel(node, index)
            },
        )
    }

    private fun parseChannel(node: JsonNode, index: Int): ChannelDocument {
        val context = "Animation clip channel[$index]"
        val objectNode = node.requireObject(context)
        return ChannelDocument(
            boneIndex = objectNode.requiredInt("boneIndex", context),
            translation = objectNode.requiredArray("translation", context).mapIndexed { keyIndex, key ->
                parseVectorKey(key, "$context.translation[$keyIndex]")
            },
            rotation = objectNode.requiredArray("rotation", context).mapIndexed { keyIndex, key ->
                parseQuaternionKey(key, "$context.rotation[$keyIndex]")
            },
            scale = objectNode.requiredArray("scale", context).mapIndexed { keyIndex, key ->
                parseVectorKey(key, "$context.scale[$keyIndex]")
            },
        )
    }

    private fun parseVectorKey(node: JsonNode, context: String): VectorKeyDocument {
        val objectNode = node.requireObject(context)
        return VectorKeyDocument(
            timeSeconds = objectNode.requiredFiniteFloat("timeSeconds", context),
            value = parseVector3(objectNode.requiredNode("value", context), "$context.value"),
        )
    }

    private fun parseQuaternionKey(node: JsonNode, context: String): QuaternionKeyDocument {
        val objectNode = node.requireObject(context)
        return QuaternionKeyDocument(
            timeSeconds = objectNode.requiredFiniteFloat("timeSeconds", context),
            value = parseQuaternion(objectNode.requiredNode("value", context), "$context.value"),
        )
    }

    private fun parseStateMachineDocument(root: ObjectNode): AnimationStateMachineDocument {
        val context = "Animation state machine document"
        return AnimationStateMachineDocument(
            schemaVersion = root.requiredInt("schemaVersion", context),
            name = root.requiredText("name", context),
            units = parseUnits(root.requiredObject("units", context), "$context units"),
            initialState = root.requiredText("initialState", context),
            parameters = root.requiredArray("parameters", context).mapIndexed { index, node ->
                parseParameter(node, index)
            },
            states = root.requiredArray("states", context).mapIndexed { index, node ->
                parseState(node, index)
            },
            transitions = root.requiredArray("transitions", context).mapIndexed { index, node ->
                parseTransition(node, index)
            },
        )
    }

    private fun parseParameter(node: JsonNode, index: Int): AnimationParameterDocument {
        val context = "Animation state machine parameter[$index]"
        val objectNode = node.requireObject(context)
        val type = parseParameterType(objectNode.requiredText("type", context), "$context type")
        val defaultValue: Any = when (type) {
            AnimationParameterType.FLOAT ->
                objectNode.requiredFiniteFloat("defaultValue", context)
            AnimationParameterType.BOOL -> objectNode.requiredBoolean("defaultValue", context)
            AnimationParameterType.STRING -> objectNode.requiredText("defaultValue", context)
        }
        return AnimationParameterDocument(
            name = objectNode.requiredText("name", context),
            type = type,
            defaultValue = defaultValue,
        )
    }

    private fun parseState(node: JsonNode, index: Int): AnimationStateDocument {
        val context = "Animation state machine state[$index]"
        val objectNode = node.requireObject(context)
        return AnimationStateDocument(
            name = objectNode.requiredText("name", context),
            clip = objectNode.requiredText("clip", context),
            loop = objectNode.requiredBoolean("loop", context),
            speed = objectNode.requiredFiniteFloat("speed", context),
            startTimeSeconds = objectNode.requiredFiniteFloat("startTimeSeconds", context),
        )
    }

    private fun parseTransition(node: JsonNode, index: Int): AnimationTransitionDocument {
        val context = "Animation state machine transition[$index]"
        val objectNode = node.requireObject(context)
        return AnimationTransitionDocument(
            from = objectNode.requiredText("from", context),
            to = objectNode.requiredText("to", context),
            conditions = objectNode.requiredArray("conditions", context).mapIndexed {
                    conditionIndex,
                    conditionNode,
                ->
                parseCondition(conditionNode, "$context.conditions[$conditionIndex]")
            },
            durationSeconds = objectNode.requiredFiniteFloat("durationSeconds", context),
            priority = objectNode.requiredInt("priority", context),
        )
    }

    private fun parseCondition(node: JsonNode, context: String): AnimationConditionDocument {
        val objectNode = node.requireObject(context)
        val type = parseConditionType(objectNode.requiredText("type", context), "$context field 'type'")
        val parameter = objectNode.requiredText("parameter", context)
        return when (type) {
            AnimationConditionType.NUMERIC -> AnimationConditionDocument(
                type = type,
                parameter = parameter,
                comparison = parseNumericComparison(
                    objectNode.requiredText("comparison", context),
                    "$context field 'comparison'",
                ),
                value = objectNode.requiredFiniteFloat("value", context),
            )
            AnimationConditionType.BOOL -> {
                rejectComparison(objectNode, type, context)
                AnimationConditionDocument(
                    type = type,
                    parameter = parameter,
                    value = objectNode.requiredBoolean("value", context),
                )
            }
            AnimationConditionType.STRING -> {
                rejectComparison(objectNode, type, context)
                AnimationConditionDocument(
                    type = type,
                    parameter = parameter,
                    value = objectNode.requiredText("value", context),
                )
            }
        }
    }

    private fun rejectComparison(objectNode: ObjectNode, type: AnimationConditionType, context: String) {
        val comparison = objectNode.get("comparison")
        if (comparison != null && !comparison.isNull) {
            throw AnimationFormatException(
                "$context of type $type must not declare field 'comparison'",
            )
        }
    }

    private fun parseParameterType(text: String, context: String): AnimationParameterType =
        AnimationParameterType.entries.firstOrNull { it.name == text }
            ?: throw AnimationFormatException(
                "$context has unsupported parameter type '$text' " +
                    "(supported: ${AnimationParameterType.entries.joinToString(", ") { it.name }})",
            )

    private fun parseConditionType(text: String, context: String): AnimationConditionType =
        AnimationConditionType.entries.firstOrNull { it.name == text }
            ?: throw AnimationFormatException(
                "$context has unsupported condition type '$text' " +
                    "(supported: ${AnimationConditionType.entries.joinToString(", ") { it.name }})",
            )

    private fun parseNumericComparison(text: String, context: String): NumericComparison =
        NumericComparison.entries.firstOrNull { it.name == text }
            ?: throw AnimationFormatException(
                "$context has unsupported numeric comparison '$text' " +
                    "(supported: ${NumericComparison.entries.joinToString(", ") { it.name }})",
            )

    private fun SkeletonDocument.toSkeleton(): Skeleton {
        if (id.isBlank()) {
            throw AnimationFormatException("Skeleton document id must not be blank")
        }
        if (name.isBlank()) {
            throw AnimationFormatException("Skeleton document name must not be blank")
        }
        val coreBones = bones.map { bone ->
            Bone(
                name = bone.name,
                parentIndex = bone.parentIndex,
                bindPose = bone.bindPose.toTransform(),
            )
        }
        return Skeleton(coreBones, allowMultipleRoots = allowMultipleRoots)
    }

    private fun TransformDocument.toTransform(): Transform = Transform(
        translation = translation.toVec3(),
        rotation = rotation.toQuat(),
        scale = scale.toVec3(),
    )

    private fun Vector3Document.toVec3(): Vec3 = Vec3(x, y, z)

    private fun QuaternionDocument.toQuat(): Quat = Quat(x, y, z, w)

    private fun AnimationClipDocument.toClip(): AnimationClip {
        if (name.isBlank()) {
            throw AnimationFormatException("Animation clip name must not be blank")
        }
        if (!durationSeconds.isFinite() || durationSeconds <= 0f) {
            throw AnimationFormatException(
                "Animation clip '$name' duration must be finite and > 0, got $durationSeconds",
            )
        }
        if (channels.isEmpty()) {
            throw AnimationFormatException(
                "Animation clip '$name' must contain at least one bone channel",
            )
        }
        val seen = HashSet<Int>(channels.size)
        val coreChannels = channels.map { channel ->
            if (channel.boneIndex < 0) {
                throw AnimationFormatException(
                    "Animation clip '$name' has negative bone channel index ${channel.boneIndex}",
                )
            }
            if (!seen.add(channel.boneIndex)) {
                throw AnimationFormatException(
                    "Animation clip '$name' has duplicate channels for bone ${channel.boneIndex}",
                )
            }
            BoneChannel(
                boneIndex = channel.boneIndex,
                translation = channel.translation.map { key ->
                    VectorKey(key.timeSeconds, key.value.toVec3())
                },
                rotation = channel.rotation.map { key ->
                    QuatKey(key.timeSeconds, key.value.toQuat())
                },
                scale = channel.scale.map { key ->
                    VectorKey(key.timeSeconds, key.value.toVec3())
                },
            )
        }
        return AnimationClip(name, durationSeconds, coreChannels)
    }

    private fun Skeleton.toDocument(id: String, name: String): SkeletonDocument = SkeletonDocument(
        schemaVersion = AnimationFormat.CURRENT_VERSION,
        id = id,
        name = name,
        units = AnimationUnits.CANONICAL,
        allowMultipleRoots = allowMultipleRoots,
        bones = bones.map { bone ->
            BoneDocument(
                name = bone.name,
                parentIndex = bone.parentIndex,
                bindPose = bone.bindPose.toDocument(),
            )
        },
    )

    private fun Transform.toDocument(): TransformDocument = TransformDocument(
        translation = translation.toDocument(),
        rotation = rotation.toDocument(),
        scale = scale.toDocument(),
    )

    private fun Vec3.toDocument(): Vector3Document = Vector3Document(x, y, z)

    private fun Quat.toDocument(): QuaternionDocument = QuaternionDocument(x, y, z, w)

    private fun AnimationClip.toDocument(): AnimationClipDocument = AnimationClipDocument(
        schemaVersion = AnimationFormat.CURRENT_VERSION,
        name = name,
        durationSeconds = durationSeconds,
        units = AnimationUnits.CANONICAL,
        channels = channels.sortedBy { it.boneIndex }.map { channel ->
            ChannelDocument(
                boneIndex = channel.boneIndex,
                translation = channel.translation.sortedBy { it.timeSeconds }.map { key ->
                    VectorKeyDocument(key.timeSeconds, key.value.toDocument())
                },
                rotation = channel.rotation.sortedBy { it.timeSeconds }.map { key ->
                    QuaternionKeyDocument(key.timeSeconds, key.value.toDocument())
                },
                scale = channel.scale.sortedBy { it.timeSeconds }.map { key ->
                    VectorKeyDocument(key.timeSeconds, key.value.toDocument())
                },
            )
        },
    )

    private fun AnimationStateMachineDocument.toStateMachine(
        skeleton: Skeleton,
        clips: Map<String, AnimationClip>,
    ): AnimationStateMachine {
        if (name.isBlank()) {
            throw AnimationFormatException("Animation state machine document name must not be blank")
        }
        if (initialState.isBlank()) {
            throw AnimationFormatException("Animation state machine initialState must not be blank")
        }
        val declaredParameters = parameters.map { parameter ->
            val value = when (parameter.type) {
                AnimationParameterType.FLOAT -> {
                    val number = parameter.defaultValue as? Number
                        ?: throw AnimationFormatException(
                            "Animation parameter '${parameter.name}' default value must be a number",
                        )
                    val default = number.toFloat()
                    if (!default.isFinite()) {
                        throw AnimationFormatException(
                            "Animation parameter '${parameter.name}' default value must be finite, " +
                                "got $default",
                        )
                    }
                    AnimationParameterValue.FloatValue(default)
                }
                AnimationParameterType.BOOL -> AnimationParameterValue.BoolValue(
                    parameter.defaultValue as? Boolean
                        ?: throw AnimationFormatException(
                            "Animation parameter '${parameter.name}' default value must be a boolean",
                        ),
                )
                AnimationParameterType.STRING -> AnimationParameterValue.StringValue(
                    parameter.defaultValue as? String
                        ?: throw AnimationFormatException(
                            "Animation parameter '${parameter.name}' default value must be a string",
                        ),
                )
            }
            AnimationParameter(parameter.name, parameter.type, value)
        }
        val coreStates = states.map { state ->
            if (state.clip.isBlank()) {
                throw AnimationFormatException(
                    "Animation state '${state.name}' clip reference must not be blank",
                )
            }
            val clip = clips[state.clip] ?: throw AnimationFormatException(
                "Animation state '${state.name}' references unknown clip '${state.clip}'",
            )
            AnimationState(
                name = state.name,
                clip = clip,
                loop = state.loop,
                speed = state.speed,
                startTimeSeconds = state.startTimeSeconds,
            )
        }
        val coreTransitions = transitions.map { transition ->
            AnimationTransition(
                from = transition.from,
                to = transition.to,
                conditions = transition.conditions.map { it.toCoreCondition() },
                durationSeconds = transition.durationSeconds,
                priority = transition.priority,
            )
        }
        return AnimationStateMachine(
            skeleton = skeleton,
            states = coreStates,
            initialState = initialState,
            transitions = coreTransitions,
            parameters = AnimationParameterSet(declaredParameters),
        )
    }

    private fun AnimationConditionDocument.toCoreCondition(): AnimationCondition = when (type) {
        AnimationConditionType.NUMERIC -> {
            val comparison = comparison ?: throw AnimationFormatException(
                "Animation NUMERIC condition for '$parameter' must declare a comparison",
            )
            val number = value as? Number ?: throw AnimationFormatException(
                "Animation NUMERIC condition for '$parameter' must compare against a number",
            )
            val threshold = number.toFloat()
            if (!threshold.isFinite()) {
                throw AnimationFormatException(
                    "Animation NUMERIC condition for '$parameter' must compare against a finite " +
                        "value, got $threshold",
                )
            }
            AnimationCondition.Numeric(parameter, comparison, threshold)
        }
        AnimationConditionType.BOOL -> {
            if (comparison != null) {
                throw AnimationFormatException(
                    "Animation BOOL condition for '$parameter' must not declare a comparison",
                )
            }
            AnimationCondition.BoolEquals(
                parameter,
                value as? Boolean ?: throw AnimationFormatException(
                    "Animation BOOL condition for '$parameter' must compare against a boolean",
                ),
            )
        }
        AnimationConditionType.STRING -> {
            if (comparison != null) {
                throw AnimationFormatException(
                    "Animation STRING condition for '$parameter' must not declare a comparison",
                )
            }
            AnimationCondition.StringEquals(
                parameter,
                value as? String ?: throw AnimationFormatException(
                    "Animation STRING condition for '$parameter' must compare against a string",
                ),
            )
        }
    }

    private fun AnimationStateMachine.toStateMachineDocument(name: String): AnimationStateMachineDocument =
        AnimationStateMachineDocument(
            schemaVersion = AnimationFormat.CURRENT_VERSION,
            name = name,
            units = AnimationUnits.CANONICAL,
            initialState = initialState,
            parameters = parameters.declarations.map { parameter ->
                AnimationParameterDocument(
                    name = parameter.name,
                    type = parameter.type,
                    defaultValue = when (val value = parameter.defaultValue) {
                        is AnimationParameterValue.FloatValue -> value.value
                        is AnimationParameterValue.BoolValue -> value.value
                        is AnimationParameterValue.StringValue -> value.value
                    },
                )
            },
            states = states.map { state ->
                AnimationStateDocument(
                    name = state.name,
                    clip = state.clip.name,
                    loop = state.loop,
                    speed = state.speed,
                    startTimeSeconds = state.startTimeSeconds,
                )
            },
            transitions = transitions.map { transition ->
                AnimationTransitionDocument(
                    from = transition.from,
                    to = transition.to,
                    conditions = transition.conditions.map { it.toDocument() },
                    durationSeconds = transition.durationSeconds,
                    priority = transition.priority,
                )
            },
        )

    private fun AnimationCondition.toDocument(): AnimationConditionDocument = when (this) {
        is AnimationCondition.Numeric -> AnimationConditionDocument(
            type = AnimationConditionType.NUMERIC,
            parameter = parameter,
            comparison = comparison,
            value = value,
        )
        is AnimationCondition.BoolEquals -> AnimationConditionDocument(
            type = AnimationConditionType.BOOL,
            parameter = parameter,
            value = value,
        )
        is AnimationCondition.StringEquals -> AnimationConditionDocument(
            type = AnimationConditionType.STRING,
            parameter = parameter,
            value = value,
        )
    }
}

private fun JsonNode.requireObject(context: String): ObjectNode {
    if (this !is ObjectNode) {
        throw AnimationFormatException("$context must be an object")
    }
    return this
}

private fun ObjectNode.requiredNode(field: String, context: String): JsonNode {
    val node = get(field)
    if (node == null || node.isNull) {
        throw AnimationFormatException("$context is missing required field '$field'")
    }
    return node
}

private fun ObjectNode.requiredObject(field: String, context: String): ObjectNode =
    requiredNode(field, context).requireObject("$context field '$field'")

private fun ObjectNode.requiredArray(field: String, context: String): JsonNode {
    val node = requiredNode(field, context)
    if (!node.isArray) {
        throw AnimationFormatException("$context field '$field' must be an array")
    }
    return node
}

private fun ObjectNode.requiredText(field: String, context: String): String {
    val node = requiredNode(field, context)
    if (!node.isTextual) {
        throw AnimationFormatException("$context field '$field' must be a string")
    }
    return node.textValue()
}

private fun ObjectNode.requiredInt(field: String, context: String): Int {
    val node = requiredNode(field, context)
    if (!node.isIntegralNumber || !node.canConvertToInt()) {
        throw AnimationFormatException("$context field '$field' must be an integer")
    }
    return node.intValue()
}

private fun ObjectNode.requiredBoolean(field: String, context: String): Boolean {
    val node = requiredNode(field, context)
    if (!node.isBoolean) {
        throw AnimationFormatException("$context field '$field' must be a boolean")
    }
    return node.booleanValue()
}

private fun ObjectNode.requiredFiniteFloat(field: String, context: String): Float =
    requiredNode(field, context).finiteFloat("$context field '$field'")

private fun JsonNode.finiteFloat(context: String): Float {
    if (!isNumber) {
        if (isTextual && textValue() in NON_FINITE_TEXT) {
            throw AnimationFormatException(
                "$context must be finite, got '${textValue()}'",
            )
        }
        throw AnimationFormatException("$context must be a number")
    }
    val value = floatValue()
    if (!value.isFinite()) {
        throw AnimationFormatException("$context must be finite, got ${asText()}")
    }
    return value
}

private val NON_FINITE_TEXT = setOf("NaN", "Infinity", "-Infinity")
