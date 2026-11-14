import hashlib
import json
import math
import struct
import tempfile
import unittest
from pathlib import Path

try:
    from . import import_glb
except ImportError:  # прямой запуск из каталога tools/
    import import_glb

convert_glb = import_glb.convert_glb


PNG = bytes.fromhex(
    "89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c489"
    "0000000d49444154789c63f8cfc0f01f00050500015d0b2a340000000049454e44ae426082"
)


def pad4(data, fill=b" "):
    return data + fill * ((-len(data)) % 4)


def make_glb(*, short_bin=False, mode=4, normals=True, uvs=True, external=False,
             animation=False, skin=False, transform=False, interleaved=True):
    # Two triangles; the second has its own material and no texture.
    vertices = [
        ((0, 0, 0), (0, 0, 1), (0, 0)),
        ((1, 0, 0), (0, 0, 1), (1, 0)),
        ((0, 1, 0), (0, 0, 1), (0, 1)),
        ((0, 0, 1), (0, 1, 0), (0, 0)),
        ((1, 0, 1), (0, 1, 0), (1, 0)),
        ((0, 0, 2), (0, 1, 0), (0, 1)),
    ]
    blob = bytearray()
    buffer_views = []
    accessors = []

    def view(data, target=None, stride=None):
        while len(blob) % 4:
            blob.append(0)
        offset = len(blob)
        blob.extend(data)
        item = {"buffer": 0, "byteOffset": offset, "byteLength": len(data)}
        if target is not None:
            item["target"] = target
        if stride is not None:
            item["byteStride"] = stride
        buffer_views.append(item)
        return len(buffer_views) - 1

    def accessor(data, component_type, count, kind, target=None):
        index = view(data, target)
        accessors.append({"bufferView": index, "componentType": component_type,
                          "count": count, "type": kind})
        return len(accessors) - 1

    primitives = []
    for primitive_index in range(2):
        attrs = {}
        vertex_data = bytearray()
        for position, normal, uv in vertices[primitive_index * 3:primitive_index * 3 + 3]:
            vertex_data.extend(struct.pack("<3f", *position))
            if normals:
                vertex_data.extend(struct.pack("<3f", *normal))
            if uvs:
                vertex_data.extend(struct.pack("<2f", *uv))
        if interleaved:
            stride = 12 + (12 if normals else 0) + (8 if uvs else 0)
            vi = view(vertex_data, 34962, stride)
            attrs["POSITION"] = len(accessors)
            accessors.append({"bufferView": vi, "componentType": 5126, "count": 3, "type": "VEC3"})
            offset = 12
            if normals:
                attrs["NORMAL"] = len(accessors)
                accessors.append({"bufferView": vi, "byteOffset": offset,
                                  "componentType": 5126, "count": 3, "type": "VEC3"})
                offset += 12
            if uvs:
                attrs["TEXCOORD_0"] = len(accessors)
                accessors.append({"bufferView": vi, "byteOffset": offset,
                                  "componentType": 5126, "count": 3, "type": "VEC2"})
        else:
            attrs["POSITION"] = accessor(b"".join(struct.pack("<3f", *v[0]) for v in vertices[primitive_index * 3:primitive_index * 3 + 3]), 5126, 3, "VEC3", 34962)
            if normals:
                attrs["NORMAL"] = accessor(b"".join(struct.pack("<3f", *v[1]) for v in vertices[primitive_index * 3:primitive_index * 3 + 3]), 5126, 3, "VEC3", 34962)
            if uvs:
                attrs["TEXCOORD_0"] = accessor(b"".join(struct.pack("<2f", *v[2]) for v in vertices[primitive_index * 3:primitive_index * 3 + 3]), 5126, 3, "VEC2", 34962)
        indices = accessor(struct.pack("<3H", 0, 1, 2), 5123, 3, "SCALAR", 34963)
        material = {"pbrMetallicRoughness": {"baseColorFactor": [1, 1, 1, 1]}}
        if primitive_index == 0:
            if external:
                images = [{"uri": "outside.png"}]
            else:
                images = [{"bufferView": view(PNG), "mimeType": "image/png"}]
            material["pbrMetallicRoughness"]["baseColorTexture"] = {"index": 0}
        primitives.append({"attributes": attrs, "indices": indices, "mode": mode,
                           "material": primitive_index})

    document = {
        "asset": {"version": "2.0"},
        "scene": 0,
        "scenes": [{"nodes": [0]}],
        "nodes": [{"mesh": 0}],
        "meshes": [{"primitives": primitives}],
        "materials": [
            {"pbrMetallicRoughness": {"baseColorFactor": [1, 1, 1, 1], **({"baseColorTexture": {"index": 0}} if not external or True else {})}},
            {"pbrMetallicRoughness": {"baseColorFactor": [0.5, 0.25, 0.125, 1]}},
        ],
        "bufferViews": buffer_views,
        "accessors": accessors,
        "buffers": [{"byteLength": len(blob) - (4 if short_bin else 0)}],
    }
    if not external:
        document["images"] = images
        document["textures"] = [{"source": 0}]
    else:
        document["images"] = images
        document["textures"] = [{"source": 0}]
    if transform:
        document["nodes"][0]["matrix"] = [0, 2, 0, 0, -2, 0, 0, 0, 0, 0, 2, 0, 3, 4, 5, 1]
    if animation:
        document["animations"] = [{"channels": [], "samplers": []}]
    if skin:
        document["skins"] = [{"joints": [0]}]
    json_chunk = pad4(json.dumps(document, separators=(",", ":")).encode())
    binary_chunk = pad4(bytes(blob), b"\0")
    total = 12 + 8 + len(json_chunk) + 8 + len(binary_chunk)
    return (struct.pack("<4sII", b"glTF", 2, total)
            + struct.pack("<I4s", len(json_chunk), b"JSON") + json_chunk
            + struct.pack("<I4s", len(binary_chunk), b"BIN\0") + binary_chunk)


class ImportGlbTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)

    def tearDown(self):
        self.temp.cleanup()

    def convert(self, data=None, name="source.glb"):
        source = self.root / name
        source.write_bytes(make_glb() if data is None else data)
        return source, convert_glb(source, self.root / "out", "habitable")

    def test_converts_interleaved_geometry_materials_and_embedded_texture(self):
        source = self.root / "earth.glb"
        source.write_bytes(make_glb())
        original = source.read_bytes()
        result = convert_glb(source, self.root / "out", "habitable")
        self.assertEqual(result["formatVersion"], 1)
        self.assertEqual(result["modelId"], "habitable")
        self.assertEqual(len(result["primitives"]), 2)
        self.assertEqual(source.read_bytes(), original)
        output = self.root / "out"
        self.assertEqual(output.joinpath("geometry.bin").read_bytes()[:4], b"OCM1")
        self.assertEqual(output.joinpath("basecolor-0.png").read_bytes(), PNG)
        self.assertEqual(result["primitives"][1]["material"]["baseColorFactor"], [0.5, 0.25, 0.125, 1])
        self.assertTrue(math.isclose(result["bounds"]["radius"], 1.0))
        self.assertEqual(result["sourceSha256"], hashlib.sha256(original).hexdigest())

    def test_repeated_conversion_is_deterministic(self):
        source = self.root / "earth.glb"
        source.write_bytes(make_glb())
        convert_glb(source, self.root / "out", "habitable")
        first = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in (self.root / "out").iterdir()}
        convert_glb(source, self.root / "out", "habitable")
        second = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in (self.root / "out").iterdir()}
        self.assertEqual(first, second)

    def test_applies_default_scene_matrix_and_inverse_transpose_normal(self):
        source, result = self.convert(make_glb(transform=True, interleaved=False))
        raw = (self.root / "out" / "geometry.bin").read_bytes()
        vertex_count = struct.unpack_from("<I", raw, 8)[0]
        values = struct.unpack_from("<8f", raw, 16)
        self.assertEqual(vertex_count, 3)
        self.assertAlmostEqual(values[0], 1.0 / math.sqrt(6.0))
        self.assertAlmostEqual(values[1], -1.0 / math.sqrt(6.0))
        self.assertAlmostEqual(values[2], -2.0 / math.sqrt(6.0))
        normal_length = math.sqrt(sum(v * v for v in values[3:6]))
        self.assertAlmostEqual(normal_length, 1.0)
        self.assertAlmostEqual(values[4], 0.0)
        self.assertAlmostEqual(values[5], 1.0)

    def test_rejects_invalid_inputs(self):
        cases = {
            "short BIN": make_glb(short_bin=True),
            "triangle fan": make_glb(mode=5),
            "missing normals": make_glb(normals=False),
            "missing UVs": make_glb(uvs=False),
            "external image": make_glb(external=True),
            "animation": make_glb(animation=True),
            "skin": make_glb(skin=True),
        }
        for name, data in cases.items():
            with self.subTest(name=name):
                source = self.root / "bad.glb"
                source.write_bytes(data)
                with self.assertRaises(ValueError):
                    convert_glb(source, self.root / "bad-out", "habitable")

    def test_rejects_out_of_range_accessor(self):
        data = bytearray(make_glb())
        json_length = struct.unpack_from("<I", data, 12)[0]
        document = json.loads(data[20:20 + json_length])
        document["accessors"][0]["count"] = 10000
        encoded = pad4(json.dumps(document, separators=(",", ":")).encode())
        rebuilt = bytearray(data[:12])
        rebuilt.extend(struct.pack("<I4s", len(encoded), b"JSON"))
        rebuilt.extend(encoded)
        rebuilt.extend(data[20 + json_length:])
        struct.pack_into("<I", rebuilt, 8, len(rebuilt))
        with self.assertRaises(ValueError):
            self.convert(bytes(rebuilt))

    def test_rejects_invalid_model_id(self):
        source = self.root / "earth.glb"
        source.write_bytes(make_glb())
        with self.assertRaises(ValueError):
            convert_glb(source, self.root / "out", "../escape")


if __name__ == "__main__":
    unittest.main()
