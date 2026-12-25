extends SceneTree

# Bundled helper for `oncraft-godot-migrate --godot`.
#
# Runs inside a real Godot 4.x installation:
#   godot --headless --path <project> --script <this file> -- --request <request.json>
#
# The request file is written by the Kotlin tool and contains:
#   {
#     "format": "oncraft.godot-export-request",
#     "version": 1,
#     "outputDirectory": "<absolute directory>",
#     "manifestPath": "<absolute raw manifest path>",
#     "scenes": [{"path": "scenes/main.tscn", "glb": "scenes/main.glb"}]
#   }
#
# For every scene the script instantiates the PackedScene, exports it with
# GLTFDocument and records a deterministic structural manifest (nodes, lights,
# cameras, scripts, collision hints, unsupported nodes). The Kotlin tool parses
# the glTF output for material/image information and normalizes/sorts the final
# manifest and report. GDScript is never translated or executed as gameplay.

const FORMAT := "oncraft.godot-scene-export"
const VERSION := 1

func _initialize() -> void:
	var request_path := _request_path_from_args(OS.get_cmdline_user_args())
	if request_path.is_empty():
		printerr("oncraft-godot-export: missing --request <path> argument")
		quit(2)
		return

	var request_file := FileAccess.open(request_path, FileAccess.READ)
	if request_file == null:
		printerr("oncraft-godot-export: cannot open request file: " + request_path)
		quit(3)
		return
	var request_text := request_file.get_as_text()
	request_file.close()

	var parsed = JSON.parse_string(request_text)
	if typeof(parsed) != TYPE_DICTIONARY:
		printerr("oncraft-godot-export: request is not a JSON object")
		quit(3)
		return
	var request: Dictionary = parsed
	var output_directory := str(request.get("outputDirectory", ""))
	var manifest_path := str(request.get("manifestPath", ""))
	if output_directory.is_empty() or manifest_path.is_empty():
		printerr("oncraft-godot-export: request must contain outputDirectory and manifestPath")
		quit(3)
		return

	var scenes: Array = []
	var raw_entries = request.get("scenes", [])
	if typeof(raw_entries) == TYPE_ARRAY:
		for entry in raw_entries:
			if typeof(entry) == TYPE_DICTIONARY:
				scenes.append(_export_scene(entry, output_directory))

	var version_info: Dictionary = Engine.get_version_info()
	var manifest := {
		"format": FORMAT,
		"version": VERSION,
		"godotVersion": str(version_info.get("string", "")),
		"scenes": scenes,
	}
	var manifest_file := FileAccess.open(manifest_path, FileAccess.WRITE)
	if manifest_file == null:
		printerr("oncraft-godot-export: cannot write manifest: " + manifest_path)
		quit(4)
		return
	manifest_file.store_string(JSON.stringify(manifest, "  ", true))
	manifest_file.store_string("\n")
	manifest_file.close()
	quit(0)

func _request_path_from_args(args: PackedStringArray) -> String:
	var index := 0
	while index < args.size():
		if args[index] == "--request" and index + 1 < args.size():
			return args[index + 1]
		index += 1
	return ""

func _export_scene(entry: Dictionary, output_directory: String) -> Dictionary:
	var scene_path := str(entry.get("path", ""))
	var glb_relative := str(entry.get("glb", ""))
	var result := {
		"path": scene_path,
		"status": "failed",
		"glb": null,
		"error": null,
		"rootType": null,
		"nodes": [],
		"lights": [],
		"cameras": [],
		"scripts": [],
		"collisionHints": [],
		"unsupportedNodes": [],
		"warnings": [],
	}
	if scene_path.is_empty() or glb_relative.is_empty():
		result["error"] = "request entry has no scene path or glb path"
		return result
	var resource_path := "res://" + scene_path
	var resource = ResourceLoader.load(resource_path)
	if resource == null:
		result["error"] = "cannot load scene " + resource_path
		return result
	if not (resource is PackedScene):
		result["error"] = resource_path + " is not a PackedScene"
		return result
	var packed: PackedScene = resource
	var root: Node = packed.instantiate()
	if root == null:
		result["error"] = "cannot instantiate scene " + resource_path
		return result

	# Collect structure before glTF export so failed scenes still report nodes,
	# scripts, collision hints and unsupported nodes honestly.
	result["rootType"] = root.get_class()
	_collect_node(root, ".", "", "", result)

	var target_path := output_directory.path_join(glb_relative)
	var document := GLTFDocument.new()
	var state := GLTFState.new()
	var error := document.append_from_scene(root, state)
	if error != OK:
		result["error"] = "GLTFDocument.append_from_scene failed with error " + str(error)
		root.free()
		return result
	error = document.write_to_filesystem(state, target_path)
	if error != OK:
		result["error"] = "GLTFDocument.write_to_filesystem failed with error " + str(error)
		root.free()
		return result

	result["status"] = "exported"
	result["glb"] = glb_relative
	root.free()
	return result

func _collect_node(node: Node, path: String, body_path: String, body_type: String, result: Dictionary) -> void:
	var node_type := node.get_class()
	var info := {
		"path": path,
		"name": str(node.name),
		"type": node_type,
	}
	if node is Node3D:
		# Local transform relative to the parent, rotation in degrees so the
		# OnCraft SceneTransform document can consume it without unit surprises.
		info["transform"] = {
			"position": _vec3_array(node.position),
			"rotation": _vec3_array_degrees(node.rotation),
			"scale": _vec3_array(node.scale),
		}
	result["nodes"].append(info)

	var current_body_path := body_path
	var current_body_type := body_type
	if node is CollisionObject3D:
		current_body_path = path
		current_body_type = node_type

	if node is Light3D:
		result["lights"].append(_light_info(node, path, node_type))
	if node is Camera3D:
		result["cameras"].append(_camera_info(node, path, node_type))

	var script = node.get_script()
	if script != null:
		var script_path := ""
		var script_type := "Script"
		if script is Resource:
			var resource_path: String = script.resource_path
			if resource_path.begins_with("res://"):
				resource_path = resource_path.substr(6)
			script_path = resource_path
			script_type = script.get_class()
		if script_path.is_empty():
			script_path = "(embedded)"
		result["scripts"].append({
			"node": path,
			"path": script_path,
			"type": script_type,
		})

	if node is CollisionShape3D:
		result["collisionHints"].append(_collision_shape_hint(node, path, current_body_path, current_body_type))
	if node is CollisionPolygon3D:
		result["collisionHints"].append(_collision_polygon_hint(node, path, current_body_path, current_body_type))

	var unsupported_reason := _unsupported_node_reason(node, node_type)
	if not unsupported_reason.is_empty():
		result["unsupportedNodes"].append({
			"path": path,
			"type": node_type,
			"reason": unsupported_reason,
		})

	for child in node.get_children():
		var child_name := str(child.name)
		var child_path := child_name if path == "." else path + "/" + child_name
		_collect_node(child, child_path, current_body_path, current_body_type, result)

func _light_info(node: Light3D, path: String, node_type: String) -> Dictionary:
	var color: Color = node.light_color
	var info := {
		"path": path,
		"type": node_type,
		"color": [color.r, color.g, color.b],
		"energy": float(node.light_energy),
		"shadow": bool(node.shadow_enabled),
	}
	if node is OmniLight3D:
		var omni := node as OmniLight3D
		info["range"] = float(omni.omni_range)
		info["attenuation"] = float(omni.omni_attenuation)
	if node is SpotLight3D:
		var spot := node as SpotLight3D
		info["range"] = float(spot.spot_range)
		info["angle"] = float(spot.spot_angle)
		info["angleAttenuation"] = float(spot.spot_angle_attenuation)
	if node is DirectionalLight3D:
		var directional := node as DirectionalLight3D
		info["skyMode"] = int(directional.sky_mode)
	return info

func _camera_info(node: Camera3D, path: String, node_type: String) -> Dictionary:
	var orthogonal := int(node.projection) == Camera3D.PROJECTION_ORTHOGONAL
	var info := {
		"path": path,
		"type": node_type,
		"projection": "orthogonal" if orthogonal else "perspective",
		"fov": float(node.fov),
		"near": float(node.near),
		"far": float(node.far),
		"current": bool(node.current),
	}
	if orthogonal:
		info["size"] = float(node.size)
	return info

func _vec3_array(value: Vector3) -> Array:
	return [value.x, value.y, value.z]

func _vec3_array_degrees(value: Vector3) -> Array:
	return [rad_to_deg(value.x), rad_to_deg(value.y), rad_to_deg(value.z)]

func _collision_shape_hint(node: CollisionShape3D, path: String, body_path: String, body_type: String) -> Dictionary:
	var hint := {
		"node": path,
		"body": body_path if not body_path.is_empty() else null,
		"bodyType": body_type if not body_type.is_empty() else null,
		"shape": "None",
		"supported": false,
		"disabled": bool(node.disabled),
		"parameters": {},
	}
	var shape = node.shape
	if shape == null:
		hint["note"] = "CollisionShape3D has no shape resource"
		return hint
	var shape_type: String = shape.get_class()
	hint["shape"] = shape_type
	var parameters := {}
	if shape is BoxShape3D:
		parameters["size"] = _vec3_array((shape as BoxShape3D).size)
		hint["supported"] = true
	elif shape is SphereShape3D:
		parameters["radius"] = float((shape as SphereShape3D).radius)
		hint["supported"] = true
	elif shape is CapsuleShape3D:
		var capsule := shape as CapsuleShape3D
		parameters["radius"] = float(capsule.radius)
		parameters["height"] = float(capsule.height)
		hint["supported"] = true
	elif shape is CylinderShape3D:
		var cylinder := shape as CylinderShape3D
		parameters["radius"] = float(cylinder.radius)
		parameters["height"] = float(cylinder.height)
		hint["supported"] = true
	elif shape is ConvexPolygonShape3D:
		parameters["points"] = (shape as ConvexPolygonShape3D).points.size()
		hint["supported"] = true
	elif shape is ConcavePolygonShape3D:
		parameters["faces"] = (shape as ConcavePolygonShape3D).get_faces().size()
		hint["supported"] = true
	elif shape is SeparationRayShape3D:
		parameters["length"] = float((shape as SeparationRayShape3D).length)
		hint["supported"] = true
	else:
		hint["note"] = "Unsupported collision shape type for hints; recreate manually"
	hint["parameters"] = parameters
	return hint

func _collision_polygon_hint(node: CollisionPolygon3D, path: String, body_path: String, body_type: String) -> Dictionary:
	return {
		"node": path,
		"body": body_path if not body_path.is_empty() else null,
		"bodyType": body_type if not body_type.is_empty() else null,
		"shape": "CollisionPolygon3D",
		"supported": false,
		"disabled": bool(node.disabled),
		"parameters": {
			"vertices": node.polygon.size(),
			"depth": float(node.depth),
		},
		"note": "CollisionPolygon3D must be reconstructed manually in Jolt",
	}

func _unsupported_node_reason(node: Node, node_type: String) -> String:
	if node is Control:
		return "UI/Control nodes are not exported to glTF; rebuild the screen in Compose"
	if node is CanvasLayer:
		return "CanvasLayer UI is not exported to glTF; rebuild the screen in Compose"
	if node is AnimationPlayer or node is AnimationTree:
		return "Animation playback is not exported to glTF; port clips to :animation-core"
	if node is AudioStreamPlayer or node is AudioStreamPlayer3D or node is AudioStreamPlayer2D:
		return "Audio playback is not exported to glTF; port to :audio-engine"
	if node is GPUParticles3D or node is CPUParticles3D:
		return "Particle systems are not exported to glTF; recreate them in OnCraft"
	if node is CollisionObject3D or node is CollisionShape3D or node is CollisionPolygon3D:
		return "Collision nodes are not exported to glTF; collisionHints lists shapes to recreate in Jolt"
	if node_type.begins_with("Navigation"):
		return "Navigation is not exported to glTF; rebuild with :pathfinding/:steering"
	if node_type == "TileMap" or node_type == "TileMapLayer":
		return "Tile maps are not exported to glTF; rebuild tiles procedurally or in Compose"
	if node is Node2D:
		return "2D nodes are not exported to glTF; rebuild as Compose/UI or flat geometry"
	return ""
