"""Convert a bounded, static glTF 2.0 binary subset to OnCraft OCM1 packages."""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import re
import struct
from pathlib import Path
from typing import Iterable

MODEL_ID = re.compile(r"[a-z0-9][a-z0-9_-]*")
COMPONENTS = {
    5120: ("b", 1), 5121: ("B", 1), 5122: ("h", 2),
    5123: ("H", 2), 5125: ("I", 4), 5126: ("f", 4),
}
WIDTHS = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4, "MAT4": 16}
IDENTITY = [1.0, 0.0, 0.0, 0.0,
            0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0,
            0.0, 0.0, 0.0, 1.0]


def _required(mapping, key, context):
    if key not in mapping:
        raise ValueError(f"{context}: missing {key}")
    return mapping[key]


def read_glb(source: Path):
    raw = source.read_bytes()
    if len(raw) < 20 or raw[:4] != b"glTF":
        raise ValueError("Not a GLB file")
    version, total = struct.unpack_from("<II", raw, 4)
    if version != 2 or total != len(raw):
        raise ValueError("Unsupported GLB version or invalid length")
    offset = 12
    document = None
    binary = None
    while offset < len(raw):
        if offset + 8 > len(raw):
            raise ValueError("Truncated GLB chunk")
        length, kind = struct.unpack_from("<I4s", raw, offset)
        offset += 8
        if length > len(raw) - offset:
            raise ValueError("GLB chunk exceeds file")
        chunk = raw[offset:offset + length]
        offset += length
        if kind == b"JSON" and document is None:
            document = json.loads(chunk.decode("utf-8"))
        elif kind == b"BIN\0" and binary is None:
            binary = chunk
    if document is None or binary is None:
        raise ValueError("GLB requires JSON and BIN chunks")
    if document.get("asset", {}).get("version") != "2.0":
        raise ValueError("Only glTF 2.0 is supported")
    return document, binary


def mat_mul(a, b):
    return [sum(a[k * 4 + row] * b[col * 4 + k] for k in range(4))
            for col in range(4) for row in range(4)]


def node_matrix(node):
    if "matrix" in node:
        matrix = [float(v) for v in node["matrix"]]
        if len(matrix) != 16 or not all(math.isfinite(v) for v in matrix):
            raise ValueError("Invalid node matrix")
        return matrix
    translation = node.get("translation", [0.0, 0.0, 0.0])
    rotation = node.get("rotation", [0.0, 0.0, 0.0, 1.0])
    scale = node.get("scale", [1.0, 1.0, 1.0])
    if len(translation) != 3 or len(rotation) != 4 or len(scale) != 3:
        raise ValueError("Invalid node transform")
    x, y, z, w = map(float, rotation)
    length = math.sqrt(x*x + y*y + z*z + w*w)
    if length == 0:
        raise ValueError("Invalid node quaternion")
    x, y, z, w = x/length, y/length, z/length, w/length
    sx, sy, sz = map(float, scale)
    rotation_matrix = [
        1-2*(y*y+z*z), 2*(x*y+w*z), 2*(x*z-w*y), 0,
        2*(x*y-w*z), 1-2*(x*x+z*z), 2*(y*z+w*x), 0,
        2*(x*z+w*y), 2*(y*z-w*x), 1-2*(x*x+y*y), 0,
        0, 0, 0, 1,
    ]
    for col, factor in enumerate((sx, sy, sz)):
        for row in range(3):
            rotation_matrix[col*4+row] *= factor
    rotation_matrix[12:15] = list(map(float, translation))
    return rotation_matrix


def flatten_node_transforms(document):
    nodes = document.get("nodes", [])
    scene_index = document.get("scene", 0)
    scenes = document.get("scenes", [])
    if not isinstance(scene_index, int) or not 0 <= scene_index < len(scenes):
        raise ValueError("Invalid default scene")
    result = []

    def visit(index, parent, ancestry):
        if not isinstance(index, int) or not 0 <= index < len(nodes):
            raise ValueError("Invalid node index")
        if index in ancestry:
            raise ValueError("Node cycle")
        node = nodes[index]
        transform = mat_mul(parent, node_matrix(node))
        if "mesh" in node:
            result.append((node["mesh"], transform))
        for child in node.get("children", []):
            visit(child, transform, ancestry | {index})

    for root in scenes[scene_index].get("nodes", []):
        visit(root, IDENTITY, set())
    if not result:
        raise ValueError("Default scene contains no mesh")
    return result


def inverse4(matrix):
    work = [[matrix[col*4+row] for col in range(4)] + [float(row == col) for col in range(4)]
            for row in range(4)]
    for col in range(4):
        pivot = max(range(col, 4), key=lambda row: abs(work[row][col]))
        if abs(work[pivot][col]) < 1e-12:
            raise ValueError("Singular node transform")
        work[col], work[pivot] = work[pivot], work[col]
        divisor = work[col][col]
        work[col] = [value / divisor for value in work[col]]
        for row in range(4):
            if row == col:
                continue
            factor = work[row][col]
            work[row] = [a - factor*b for a, b in zip(work[row], work[col])]
    return [work[row][col+4] for col in range(4) for row in range(4)]


def read_accessor(document, binary, index, expected_type=None):
    accessors = document.get("accessors", [])
    if not isinstance(index, int) or not 0 <= index < len(accessors):
        raise ValueError("Accessor index out of range")
    accessor = accessors[index]
    if "sparse" in accessor or accessor.get("normalized"):
        raise ValueError("Sparse and normalized vertex accessors are unsupported")
    kind = _required(accessor, "type", "accessor")
    component_type = _required(accessor, "componentType", "accessor")
    if kind not in WIDTHS or component_type not in COMPONENTS:
        raise ValueError("Unsupported accessor format")
    if expected_type is not None and kind != expected_type:
        raise ValueError("Unexpected accessor type")
    count = accessor.get("count", -1)
    if not isinstance(count, int) or count < 0:
        raise ValueError("Invalid accessor count")
    if "bufferView" not in accessor:
        if count == 0:
            return []
        raise ValueError("Accessor without bufferView")
    views = document.get("bufferViews", [])
    view_index = accessor["bufferView"]
    if not isinstance(view_index, int) or not 0 <= view_index < len(views):
        raise ValueError("Buffer view index out of range")
    view = views[view_index]
    if view.get("buffer", 0) != 0:
        raise ValueError("Only buffer zero is supported")
    buffers = document.get("buffers", [])
    if not buffers or "uri" in buffers[0]:
        raise ValueError("External buffers are unsupported")
    declared_size = buffers[0].get("byteLength", -1)
    if not isinstance(declared_size, int) or not 0 <= declared_size <= len(binary):
        raise ValueError("Invalid or short BIN buffer")
    view_offset = view.get("byteOffset", 0)
    view_length = _required(view, "byteLength", "bufferView")
    accessor_offset = accessor.get("byteOffset", 0)
    if not all(isinstance(v, int) and v >= 0 for v in (view_offset, view_length, accessor_offset)):
        raise ValueError("Negative accessor offset")
    if view_offset + view_length > declared_size or accessor_offset > view_length:
        raise ValueError("Buffer view exceeds BIN chunk")
    fmt, component_size = COMPONENTS[component_type]
    width = WIDTHS[kind]
    element_size = width * component_size
    stride = view.get("byteStride", element_size)
    if not isinstance(stride, int) or stride < element_size or stride > 252 or stride % component_size:
        raise ValueError("Invalid bufferView byteStride")
    required = accessor_offset + (0 if count == 0 else (count - 1) * stride + element_size)
    if required > view_length:
        raise ValueError("Accessor exceeds bufferView")
    base = view_offset + accessor_offset
    return [struct.unpack_from("<" + fmt * width, binary, base + i*stride) for i in range(count)]


def transform_position(matrix, point):
    x, y, z = point
    return (matrix[0]*x + matrix[4]*y + matrix[8]*z + matrix[12],
            matrix[1]*x + matrix[5]*y + matrix[9]*z + matrix[13],
            matrix[2]*x + matrix[6]*y + matrix[10]*z + matrix[14])


def transform_normal(inverse, normal):
    x, y, z = normal
    values = (inverse[0]*x + inverse[1]*y + inverse[2]*z,
              inverse[4]*x + inverse[5]*y + inverse[6]*z,
              inverse[8]*x + inverse[9]*y + inverse[10]*z)
    length = math.sqrt(sum(v*v for v in values))
    if length == 0 or not math.isfinite(length):
        raise ValueError("Invalid transformed normal")
    return tuple(v / length for v in values)


def _material(document, primitive):
    materials = document.get("materials", [])
    index = primitive.get("material")
    source = materials[index] if isinstance(index, int) and 0 <= index < len(materials) else {}
    pbr = source.get("pbrMetallicRoughness", {})
    factor = pbr.get("baseColorFactor", [1.0, 1.0, 1.0, 1.0])
    if len(factor) != 4 or not all(isinstance(v, (int, float)) and math.isfinite(v) for v in factor):
        raise ValueError("Invalid baseColorFactor")
    result = {"baseColorFactor": factor,
              "alphaMode": source.get("alphaMode", "OPAQUE"),
              "alphaCutoff": source.get("alphaCutoff", 0.5)}
    texture_info = pbr.get("baseColorTexture")
    if texture_info is not None:
        textures = document.get("textures", [])
        texture_index = texture_info.get("index")
        if not isinstance(texture_index, int) or not 0 <= texture_index < len(textures):
            raise ValueError("Invalid baseColorTexture")
        images = document.get("images", [])
        image_index = textures[texture_index].get("source")
        if not isinstance(image_index, int) or not 0 <= image_index < len(images):
            raise ValueError("Invalid image source")
        image = images[image_index]
        if "uri" in image:
            raise ValueError("External URI images are unsupported")
        if "bufferView" not in image:
            raise ValueError("Embedded image has no bufferView")
        views = document.get("bufferViews", [])
        view_index = image["bufferView"]
        if not isinstance(view_index, int) or not 0 <= view_index < len(views):
            raise ValueError("Invalid image bufferView")
        view = views[view_index]
        start = view.get("byteOffset", 0)
        length = _required(view, "byteLength", "image")
        if not isinstance(start, int) or not isinstance(length, int) or start < 0 or length < 0 or start + length > len(binary_global):
            raise ValueError("Image exceeds BIN chunk")
        mime = image.get("mimeType", "")
        extension = {"image/png": "png", "image/jpeg": "jpg"}.get(mime)
        if extension is None:
            raise ValueError("Only embedded PNG/JPEG base-color images are supported")
        result["baseColorTexture"] = f"basecolor-{len(image_outputs)}.{extension}"
        image_outputs.append((result["baseColorTexture"], binary_global[start:start+length]))
    return result


def convert_glb(source: Path, destination: Path, model_id: str) -> dict:
    if not MODEL_ID.fullmatch(model_id):
        raise ValueError("Invalid model ID")
    source = Path(source)
    destination = Path(destination)
    source_bytes = source.read_bytes()
    document, binary = read_glb(source)
    if document.get("animations") or document.get("skins"):
        raise ValueError("Animated and skinned models are unsupported")
    transformed = flatten_node_transforms(document)
    meshes = document.get("meshes", [])
    collected = []
    all_positions = []
    global binary_global, image_outputs
    binary_global = binary
    image_outputs = []
    for mesh_index, matrix in transformed:
        if not isinstance(mesh_index, int) or not 0 <= mesh_index < len(meshes):
            raise ValueError("Mesh index out of range")
        inverse = inverse4(matrix)
        for primitive in meshes[mesh_index].get("primitives", []):
            if primitive.get("mode", 4) != 4:
                raise ValueError("Only triangle primitives are supported")
            attributes = primitive.get("attributes", {})
            for name in ("POSITION", "NORMAL", "TEXCOORD_0"):
                if name not in attributes:
                    raise ValueError(f"Missing {name}")
            positions = read_accessor(document, binary, attributes["POSITION"], "VEC3")
            normals = read_accessor(document, binary, attributes["NORMAL"], "VEC3")
            uvs = read_accessor(document, binary, attributes["TEXCOORD_0"], "VEC2")
            indices = read_accessor(document, binary, _required(primitive, "indices", "primitive"), "SCALAR")
            if not positions or len(positions) != len(normals) or len(positions) != len(uvs):
                raise ValueError("Vertex attribute counts differ")
            if len(indices) % 3:
                raise ValueError("Triangle index count is not divisible by three")
            flat_indices = [item[0] for item in indices]
            if any(index >= len(positions) for index in flat_indices):
                raise ValueError("Vertex index out of range")
            transformed_positions = [transform_position(matrix, p) for p in positions]
            transformed_normals = [transform_normal(inverse, n) for n in normals]
            all_positions.extend(transformed_positions)
            collected.append([transformed_positions, transformed_normals, uvs, flat_indices,
                              _material(document, primitive)])
    minimum = [min(p[axis] for p in all_positions) for axis in range(3)]
    maximum = [max(p[axis] for p in all_positions) for axis in range(3)]
    center = [(a+b)/2 for a, b in zip(minimum, maximum)]
    radius = max(math.dist(p, center) for p in all_positions)
    if not math.isfinite(radius) or radius <= 0:
        raise ValueError("Degenerate model bounds")
    scale = 1.0 / radius
    geometry = bytearray(b"OCM1" + struct.pack("<I", len(collected)))
    manifest_primitives = []
    for positions, normals, uvs, indices, material in collected:
        geometry.extend(struct.pack("<II", len(positions), len(indices)))
        for position, normal, uv in zip(positions, normals, uvs):
            normalized = [(position[axis]-center[axis])*scale for axis in range(3)]
            geometry.extend(struct.pack("<8f", *normalized, *normal, *uv))
        geometry.extend(struct.pack("<" + "I"*len(indices), *indices))
        manifest_primitives.append({"vertexCount": len(positions), "indexCount": len(indices),
                                    "material": material})
    manifest = {
        "formatVersion": 1,
        "modelId": model_id,
        "sourceSha256": hashlib.sha256(source_bytes).hexdigest(),
        "geometry": "geometry.bin",
        "bounds": {"center": [0.0, 0.0, 0.0], "radius": 1.0},
        "primitives": manifest_primitives,
    }
    destination.mkdir(parents=True, exist_ok=True)
    (destination / "geometry.bin").write_bytes(geometry)
    (destination / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    for filename, content in image_outputs:
        (destination / filename).write_bytes(content)
    return manifest


def main(argv: Iterable[str] | None = None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("--model-id", required=True)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args(argv)
    output = args.output or Path("render-lwjgl/src/main/resources/models") / args.model_id
    result = convert_glb(args.source, output, args.model_id)
    print(json.dumps({"output": str(output), "primitives": len(result["primitives"]),
                      "sourceSha256": result["sourceSha256"]}, ensure_ascii=False))


if __name__ == "__main__":
    main()
