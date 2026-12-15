#!/usr/bin/env python3
"""Optional GDScript source analysis helper for oncraft-godot-migrate.

Requires an external, user-installed ``gdtoolkit`` package (MIT) that exposes
``gdtoolkit.parser``. This helper never installs, downloads or modifies
anything; it only reads the requested project-relative ``.gd`` files and
writes one deterministic JSON result to the requested private output path.

The output is an *analysis inventory* for a manual port. It is not a
transpiler and does not generate Kotlin or Lua code.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from typing import Any, Dict, Iterable, List, Optional, Tuple

RESULT_FORMAT = "oncraft.gdscript-analysis"
RESULT_VERSION = 1
REQUEST_FORMAT = "oncraft.gdscript-analysis-request"
REQUEST_VERSION = 1

SIMPLE_NUMBER = re.compile(
    r"^[+-]?(?:0[xX][0-9a-fA-F_]+|0[bB][01_]+|[0-9][0-9_]*"
    r"(?:\.[0-9][0-9_]*)?(?:[eE][+-]?[0-9]+)?|\.[0-9][0-9_]*(?:[eE][+-]?[0-9]+)?)$"
)
SIMPLE_STRING = re.compile(
    r"^(?:[rR])?(?:\"\"\"(?:.|\n)*?\"\"\"|'''(?:.|\n)*?'''|"
    r"\"(?:\\.|[^\"\\\n])*\"|'(?:\\.|[^'\\\n])*')$"
)
EXPORT_NON_VAR_ANNOTATIONS = {"export_category", "export_group", "export_subgroup"}

API_METHOD_OWNERS = (
    "Input",
    "FileAccess",
    "DirAccess",
    "OS",
    "Engine",
    "Time",
    "ResourceLoader",
    "PackedScene",
    "PhysicsServer3D",
    "PhysicsServer2D",
    "RenderingServer",
    "Multiplayer",
    "DisplayServer",
    "AudioServer",
)
API_CLASS_NAMES = (
    "SceneTree",
    "Node",
    "Node2D",
    "Node3D",
    "CharacterBody2D",
    "CharacterBody3D",
    "RigidBody2D",
    "RigidBody3D",
    "Area2D",
    "Area3D",
    "StaticBody3D",
    "Camera2D",
    "Camera3D",
    "RayCast3D",
    "MeshInstance3D",
    "AnimationPlayer",
    "AnimationTree",
    "AudioStreamPlayer",
    "AudioStreamPlayer3D",
    "Tween",
    "Timer",
    "Control",
    "CanvasLayer",
    "HTTPRequest",
    "HTTPClient",
    "NavigationAgent3D",
    "TileMap",
    "TileMapLayer",
    "Resource",
    "PackedScene",
    "ShaderMaterial",
    "StandardMaterial3D",
)
API_STANDALONE_CALLS = (
    "get_tree",
    "preload",
    "load",
    "instantiate",
    "connect",
    "disconnect",
    "emit_signal",
    "create_tween",
    "change_scene_to_file",
    "change_scene_to_packed",
    "reload_current_scene",
    "queue_free",
    "add_child",
    "remove_child",
)

DYNAMIC_PATTERNS: Tuple[Tuple[str, re.Pattern[str], str], ...] = (
    ("await", re.compile(r"\bawait\b"), "await/coroutine; port to tick/state machine"),
    ("yield", re.compile(r"\byield\b"), "yield/coroutine; port manually"),
    (
        "dynamic-call",
        re.compile(r"\b(call|callv|call_deferred)\s*\("),
        "dynamic method call",
    ),
    (
        "dynamic-property",
        re.compile(r"\.(set|set_indexed|get|get_indexed)\s*\("),
        "dynamic property access",
    ),
    (
        "reflection",
        re.compile(r"\b(ClassDB|Expression|GDScript)\b"),
        "runtime reflection/script class",
    ),
    ("rpc", re.compile(r"\b(rpc|rpc_id)\s*\("), "multiplayer RPC call"),
    ("rpc-annotation", re.compile(r"@rpc\b"), "multiplayer @rpc annotation"),
    ("reflection", re.compile(r"\b(get_script|set_script)\s*\("), "script reflection"),
)

API_OWNER_PATTERNS: Tuple[Tuple[str, re.Pattern[str]], ...] = tuple(
    (
        owner,
        re.compile(r"\b" + re.escape(owner) + r"\.([A-Za-z_][A-Za-z0-9_]*)"),
    )
    for owner in API_METHOD_OWNERS
)
API_CLASS_PATTERNS: Tuple[Tuple[str, re.Pattern[str]], ...] = tuple(
    (class_name, re.compile(r"\b" + re.escape(class_name) + r"\b"))
    for class_name in API_CLASS_NAMES
)
API_STANDALONE_PATTERNS: Tuple[Tuple[str, re.Pattern[str]], ...] = tuple(
    (
        call,
        re.compile(r"(?<![A-Za-z0-9_])" + re.escape(call) + r"\s*\("),
    )
    for call in API_STANDALONE_CALLS
)


def write_json(path: str, payload: Dict[str, Any]) -> None:
    directory = os.path.dirname(os.path.abspath(path))
    if directory:
        os.makedirs(directory, exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as handle:
        json.dump(payload, handle, indent=2, ensure_ascii=False, sort_keys=False)
        handle.write("\n")


def error_message(error: BaseException) -> str:
    text = str(error).strip()
    if not text:
        return error.__class__.__name__
    return text


def resolve_script_path(project_directory: str, relative: str) -> str:
    if not isinstance(relative, str) or not relative:
        raise ValueError("empty script path")
    normalized = relative.replace("\\", "/")
    if normalized != relative:
        raise ValueError("script path must use forward slashes")
    if normalized.startswith("/") or (len(normalized) > 1 and normalized[1] == ":"):
        raise ValueError("absolute script path")
    parts = normalized.split("/")
    if any(part in ("", ".", "..") for part in parts):
        raise ValueError("unsafe script path")
    root = os.path.realpath(project_directory)
    candidate = os.path.realpath(os.path.join(root, *parts))
    if candidate != root and not candidate.startswith(root + os.sep):
        raise ValueError("script path escapes the project directory")
    return candidate


def simple_literal(raw: Optional[str]) -> Optional[str]:
    if raw is None:
        return None
    text = raw.strip()
    if not text:
        return None
    if text in ("true", "false", "null"):
        return text
    if SIMPLE_NUMBER.match(text):
        return text
    if SIMPLE_STRING.match(text):
        return text
    return None


def unquote_string(token_text: str) -> str:
    text = token_text.strip()
    if text[:1] in ("r", "R") and len(text) > 1 and text[1] in ("'", '"'):
        text = text[1:]
    if len(text) >= 6 and text[:3] in ('"""', "'''") and text[-3:] == text[:3]:
        return text[3:-3]
    if len(text) >= 2 and text[0] in ("'", '"') and text[-1] == text[0]:
        return text[1:-1]
    return text


def code_line_masks(lines: List[str]) -> List[str]:
    """Returns one line per source line with comments and strings blanked.

    Newlines are not present in ``lines``; triple-quoted strings are tracked
    across lines so their contents do not look like code or API usage.
    """
    masks: List[str] = []
    triple: Optional[str] = None
    for line in lines:
        out = list(line)
        i = 0
        length = len(line)
        while i < length:
            if triple is not None:
                end = line.find(triple, i)
                if end < 0:
                    for j in range(i, length):
                        out[j] = " "
                    i = length
                else:
                    for j in range(i, end + len(triple)):
                        out[j] = " "
                    i = end + len(triple)
                    triple = None
                continue
            char = line[i]
            if char == "#":
                for j in range(i, length):
                    out[j] = " "
                break
            if char in ("'", '"'):
                if line.startswith(char * 3, i):
                    triple = char * 3
                    out[i] = out[i + 1] = out[i + 2] = " "
                    i += 3
                    continue
                out[i] = " "
                i += 1
                while i < length:
                    if line[i] == "\\" and i + 1 < length:
                        out[i] = out[i + 1] = " "
                        i += 2
                        continue
                    if line[i] == char:
                        out[i] = " "
                        i += 1
                        break
                    out[i] = " "
                    i += 1
                continue
            i += 1
        masks.append("".join(out))
    return masks


def line_count_buckets(lines: List[str]) -> Tuple[int, int, int, int]:
    total = len(lines)
    blank = 0
    comment = 0
    code = 0
    for line in lines:
        stripped = line.strip()
        if not stripped:
            blank += 1
        elif stripped.startswith("#"):
            comment += 1
        else:
            code += 1
    return total, code, comment, blank


def read_quoted(line: str, start: int) -> Optional[Tuple[str, int]]:
    if start >= len(line) or line[start] not in ("'", '"'):
        return None
    quote = line[start]
    i = start + 1
    chars: List[str] = []
    while i < len(line):
        char = line[i]
        if char == "\\" and i + 1 < len(line):
            nxt = line[i + 1]
            if nxt in ("'", '"', "\\"):
                chars.append(nxt)
            elif nxt == "n":
                chars.append("\n")
            elif nxt == "t":
                chars.append("\t")
            else:
                chars.append("\\" + nxt)
            i += 2
            continue
        if char == quote:
            return "".join(chars), i + 1
        chars.append(char)
        i += 1
    return None


def scan_node_paths(lines: List[str], masks: List[str]) -> List[Dict[str, Any]]:
    paths: List[Tuple[str, int, str]] = []
    for line_number, (line, masked) in enumerate(zip(lines, masks), start=1):
        for match in re.finditer(r"\b(get_node|get_node_or_null)\b", masked):
            i = match.end()
            while i < len(line) and line[i].isspace():
                i += 1
            if i >= len(line) or line[i] != "(":
                continue
            i += 1
            while i < len(line) and line[i].isspace():
                i += 1
            if i < len(line) and line[i] == "^":
                i += 1
                while i < len(line) and line[i].isspace():
                    i += 1
            parsed = read_quoted(line, i)
            if parsed is None:
                continue
            path, end = parsed
            while end < len(line) and line[end].isspace():
                end += 1
            if end >= len(line) or line[end] != ")":
                continue
            if path.strip():
                paths.append((path.strip(), line_number, match.group(1)))
        for match in re.finditer(r"\$", masked):
            i = match.end()
            while i < len(line) and line[i].isspace():
                i += 1
            prefix = ""
            if i < len(line) and line[i] == "%":
                prefix = "%"
                i += 1
                while i < len(line) and line[i].isspace():
                    i += 1
            if i < len(line) and line[i] in ("'", '"'):
                parsed = read_quoted(line, i)
                if parsed is None:
                    continue
                path, _ = parsed
            else:
                name = re.match(r"/?[A-Za-z0-9_]+(?:/%?[A-Za-z0-9_]+)*", line[i:])
                if name is None:
                    continue
                path = name.group(0)
            path = (prefix + path).strip()
            if path:
                paths.append((path, line_number, "dollar"))
    unique = sorted(set(paths), key=lambda item: (item[1], item[2], item[0]))
    return [{"path": path, "line": line, "kind": kind} for path, line, kind in unique]


def scan_engine_apis(masks: List[str]) -> List[Dict[str, Any]]:
    usage: Dict[str, Dict[str, Any]] = {}

    def record(name: str, line_number: int, count: int = 1) -> None:
        if count <= 0:
            return
        entry = usage.setdefault(name, {"count": 0, "lines": set()})
        entry["count"] += count
        entry["lines"].add(line_number)

    for line_number, masked in enumerate(masks, start=1):
        for owner, pattern in API_OWNER_PATTERNS:
            for match in pattern.finditer(masked):
                record(owner + "." + match.group(1), line_number)
        for class_name, pattern in API_CLASS_PATTERNS:
            matches = list(pattern.finditer(masked))
            if matches:
                record(class_name, line_number, len(matches))
        for call, pattern in API_STANDALONE_PATTERNS:
            matches = list(pattern.finditer(masked))
            if matches:
                record(call, line_number, len(matches))

    result: List[Dict[str, Any]] = []
    for name in sorted(usage):
        entry = usage[name]
        result.append(
            {
                "name": name,
                "count": entry["count"],
                "lines": sorted(entry["lines"]),
            }
        )
    return result


def scan_dynamic_lines(masks: List[str]) -> List[Tuple[str, int, str]]:
    found: List[Tuple[str, int, str]] = []
    for line_number, masked in enumerate(masks, start=1):
        for kind, pattern, description in DYNAMIC_PATTERNS:
            for match in pattern.finditer(masked):
                detail = description
                if kind == "reflection" and match.group(1) not in ("get_script", "set_script"):
                    detail = match.group(1)
                elif kind == "rpc-annotation":
                    detail = "@rpc"
                elif kind == "dynamic-call":
                    detail = match.group(1)
                elif kind == "dynamic-property":
                    detail = "." + match.group(1) + "() (verify receiver: Object or Dictionary)"
                found.append((kind, line_number, detail))
    return found


def annotation_name(node: Any) -> str:
    for child in getattr(node, "children", []):
        if is_token(child, "NAME"):
            return str(child)
    return ""


def is_token(node: Any, token_type: Optional[str] = None) -> bool:
    if node is None or hasattr(node, "children"):
        return False
    if token_type is None:
        return True
    return getattr(node, "type", None) == token_type


def iter_tokens(node: Any) -> Iterable[Any]:
    if not hasattr(node, "children"):
        yield node
        return
    stack: List[Any] = list(reversed(node.children))
    while stack:
        current = stack.pop()
        if hasattr(current, "children"):
            stack.extend(reversed(current.children))
        else:
            yield current


def descendants(node: Any, name: str) -> List[Any]:
    result: List[Any] = []
    if not hasattr(node, "children"):
        return result
    stack: List[Any] = list(reversed(node.children))
    while stack:
        current = stack.pop()
        if hasattr(current, "children"):
            if str(getattr(current, "data", "")) == name:
                result.append(current)
            stack.extend(reversed(current.children))
    return result


def line_of(node: Any, default: int = 1) -> int:
    meta = getattr(node, "meta", None)
    if meta is not None:
        line = getattr(meta, "line", None)
        if isinstance(line, int) and line > 0:
            return line
    for token in iter_tokens(node):
        line = getattr(token, "line", None)
        if isinstance(line, int) and line > 0:
            return line
    return default


def slice_node(node: Any, lines: List[str]) -> Optional[str]:
    meta = getattr(node, "meta", None)
    if meta is None:
        return None
    line = getattr(meta, "line", None)
    column = getattr(meta, "column", None)
    end_line = getattr(meta, "end_line", None)
    end_column = getattr(meta, "end_column", None)
    if not all(isinstance(value, int) and value > 0 for value in (line, column, end_line, end_column)):
        return None
    if line > len(lines) or end_line > len(lines) or end_line < line:
        return None
    start_index = column - 1
    end_index = end_column - 1
    if line == end_line:
        return lines[line - 1][start_index:end_index]
    parts = [lines[line - 1][start_index:]]
    for middle in range(line, end_line - 1):
        parts.append(lines[middle])
    parts.append(lines[end_line - 1][:end_index])
    return "\n".join(parts)


def split_top_level(text: str) -> List[str]:
    parts: List[str] = []
    current: List[str] = []
    depth = 0
    quote: Optional[str] = None
    i = 0
    while i < len(text):
        char = text[i]
        if quote is not None:
            current.append(char)
            if char == "\\" and i + 1 < len(text):
                current.append(text[i + 1])
                i += 2
                continue
            if char == quote:
                quote = None
            i += 1
            continue
        if char in ("'", '"'):
            quote = char
            current.append(char)
        elif char in "([{":
            depth += 1
            current.append(char)
        elif char in ")]}":
            depth = max(0, depth - 1)
            current.append(char)
        elif char == "," and depth == 0:
            parts.append("".join(current))
            current = []
        else:
            current.append(char)
        i += 1
    tail = "".join(current)
    if tail.strip():
        parts.append(tail)
    return parts


def extract_parameters(args_node: Any, lines: List[str]) -> List[str]:
    if args_node is None:
        return []
    raw = slice_node(args_node, lines)
    if raw is None:
        raw = ""
    text = raw.strip()
    if text.startswith("("):
        text = text[1:]
    if text.endswith(")"):
        text = text[:-1]
    names: List[str] = []
    for part in split_top_level(text):
        declaration = part.strip()
        if not declaration:
            continue
        if declaration.startswith("..."):
            declaration = declaration[3:].strip()
        match = re.match(r"([A-Za-z_][A-Za-z0-9_]*)", declaration)
        if match:
            names.append(match.group(1))
        else:
            names.append(declaration.split(":", 1)[0].split("=", 1)[0].strip())
    return [name for name in names if name]


def extract_type_hint(node: Any) -> Optional[str]:
    if not hasattr(node, "children"):
        return None
    for child in node.children:
        if not is_token(child):
            if str(getattr(child, "data", "")) in ("func_args", "expr"):
                continue
            nested = extract_type_hint(child)
            if nested is not None:
                return nested
            continue
        if getattr(child, "type", None) == "TYPE_HINT":
            value = str(child).strip()
            if value:
                return value
    return None


def first_expr(node: Any) -> Any:
    found = descendants(node, "expr")
    return found[0] if found else None


def analyze_tree(tree: Any, source: str, lines: List[str]) -> Dict[str, Any]:
    functions: List[Dict[str, Any]] = []
    signals: List[Dict[str, Any]] = []
    exports: List[Dict[str, Any]] = []
    constants: List[Dict[str, Any]] = []
    dynamic_from_ast: List[Tuple[str, int, str]] = []

    masks = code_line_masks(lines)
    for node in descendants(tree, "lambda"):
        dynamic_from_ast.append(("lambda", line_of(node), "lambda/closure"))

    state: Dict[str, Any] = {"extends": None, "className": None}

    def analyze_container(container: Any, owner_class: Optional[str]) -> None:
        pending_annotations: List[str] = []
        for child in getattr(container, "children", []):
            if is_token(child):
                continue
            name = str(getattr(child, "data", ""))
            if name == "annotation":
                annotation = annotation_name(child)
                if annotation:
                    pending_annotations.append("@" + annotation)
                continue
            if name == "class_def":
                tokens = [token for token in child.children if is_token(token)]
                inner_name = None
                for token in tokens:
                    if getattr(token, "type", None) == "NAME":
                        inner_name = str(token)
                        break
                analyze_container(child, inner_name)
                pending_annotations = []
                continue
            if name in ("func_def", "static_func_def", "abstract_func_def"):
                definition = child
                if name == "static_func_def":
                    nested_defs = [
                        candidate
                        for candidate in getattr(child, "children", [])
                        if not is_token(candidate)
                        and str(getattr(candidate, "data", "")) == "func_def"
                    ]
                    if nested_defs:
                        definition = nested_defs[0]
                header = None
                for candidate in getattr(definition, "children", []):
                    if not is_token(candidate) and str(getattr(candidate, "data", "")) in (
                        "func_header",
                        "abstract_func_header",
                    ):
                        header = candidate
                        break
                if header is not None:
                    func_name = None
                    args_node = None
                    for header_child in header.children:
                        if is_token(header_child):
                            if func_name is None and getattr(header_child, "type", None) == "NAME":
                                func_name = str(header_child)
                        elif str(getattr(header_child, "data", "")) == "func_args":
                            args_node = header_child
                    if func_name:
                        functions.append(
                            {
                                "name": func_name,
                                "ownerClass": owner_class,
                                "static": name == "static_func_def",
                                "parameters": extract_parameters(args_node, lines),
                                "returnType": extract_type_hint(header),
                                "line": line_of(child),
                            }
                        )
                pending_annotations = []
                continue
            if name == "signal_stmt":
                signal_name = None
                args_node = None
                for sig_child in child.children:
                    if is_token(sig_child):
                        if signal_name is None and getattr(sig_child, "type", None) == "NAME":
                            signal_name = str(sig_child)
                    elif str(getattr(sig_child, "data", "")) == "signal_args":
                        args_node = sig_child
                if signal_name:
                    parameters = []
                    if args_node is not None:
                        for token in iter_tokens(args_node):
                            if getattr(token, "type", None) == "NAME":
                                parameters.append(str(token))
                    signals.append(
                        {"name": signal_name, "line": line_of(child), "parameters": parameters}
                    )
                pending_annotations = []
                continue
            if name in ("extends_stmt", "classname_stmt", "classname_extends_stmt") and owner_class is None:
                tokens = [token for token in iter_tokens(child)]
                strings = [
                    token
                    for token in tokens
                    if "STRING" in str(getattr(token, "type", "")).upper()
                ]
                names = [token for token in tokens if getattr(token, "type", None) == "NAME"]
                if name == "extends_stmt":
                    if strings:
                        state["extends"] = unquote_string(str(strings[0]))
                    else:
                        state["extends"] = ".".join(str(token) for token in names)
                elif name == "classname_stmt":
                    if names:
                        state["className"] = str(names[0])
                else:
                    if names:
                        state["className"] = str(names[0])
                    if strings:
                        state["extends"] = unquote_string(str(strings[0]))
                    elif len(names) > 1:
                        state["extends"] = ".".join(str(token) for token in names[1:])
                pending_annotations = []
                continue
            if name in ("class_var_stmt", "static_class_var_stmt", "const_stmt"):
                is_const = name == "const_stmt"
                declaration_name = None
                for token in iter_tokens(child):
                    if getattr(token, "type", None) == "NAME":
                        declaration_name = str(token)
                        break
                type_hint = extract_type_hint(child)
                expr = first_expr(child)
                value_raw = slice_node(expr, lines) if expr is not None else None
                value = simple_literal(value_raw)
                if declaration_name:
                    line = line_of(child)
                    if is_const:
                        constants.append(
                            {
                                "name": declaration_name,
                                "type": type_hint,
                                "value": value,
                                "line": line,
                            }
                        )
                    export_annotations = [
                        annotation
                        for annotation in pending_annotations
                        if annotation.startswith("@export")
                        and annotation[1:] not in EXPORT_NON_VAR_ANNOTATIONS
                    ]
                    if export_annotations:
                        exports.append(
                            {
                                "name": declaration_name,
                                "type": type_hint,
                                "defaultValue": value,
                                "annotations": sorted(set(export_annotations)),
                                "line": line,
                            }
                        )
                pending_annotations = []
                continue
            # Any other statement ends an annotation run.
            pending_annotations = []

    analyze_container(tree, None)

    total, code, comment, blank = line_count_buckets(lines)
    dynamic_tuples = scan_dynamic_lines(masks) + dynamic_from_ast
    unique_dynamic = sorted(set(dynamic_tuples), key=lambda item: (item[1], item[0], item[2]))
    return {
        "path": "",
        "status": "analyzed",
        "errorKind": None,
        "error": None,
        "extends": state["extends"],
        "className": state["className"],
        "lineCount": total,
        "codeLineCount": code,
        "commentLineCount": comment,
        "blankLineCount": blank,
        "functions": sorted(
            functions,
            key=lambda item: (
                item["ownerClass"] or "",
                item["line"],
                item["name"],
                ",".join(item["parameters"]),
            ),
        ),
        "signals": sorted(signals, key=lambda item: (item["line"], item["name"])),
        "exports": sorted(exports, key=lambda item: (item["line"], item["name"])),
        "constants": sorted(constants, key=lambda item: (item["line"], item["name"])),
        "nodePaths": scan_node_paths(lines, masks),
        "engineApis": scan_engine_apis(masks),
        "dynamicConstructs": [
            {"kind": kind, "line": line, "detail": detail}
            for kind, line, detail in unique_dynamic
        ],
    }


def analyze_file(gd_parser: Any, project_directory: str, relative: str) -> Dict[str, Any]:
    try:
        absolute = resolve_script_path(project_directory, relative)
    except Exception as error:
        return {
            "path": relative if isinstance(relative, str) else "",
            "status": "failed",
            "errorKind": "path",
            "error": error_message(error),
        }
    try:
        with open(absolute, "r", encoding="utf-8-sig") as handle:
            source = handle.read()
    except Exception as error:
        return {
            "path": relative,
            "status": "failed",
            "errorKind": "read",
            "error": error_message(error),
        }
    try:
        tree = gd_parser.parse(source, gather_metadata=True)
        analyzed = analyze_tree(tree, source, source.splitlines())
        analyzed["path"] = relative
        return analyzed
    except Exception as error:
        return {
            "path": relative,
            "status": "failed",
            "errorKind": "parse",
            "error": error_message(error),
        }


def main(argv: Optional[List[str]] = None) -> int:
    argument_parser = argparse.ArgumentParser(description=__doc__)
    argument_parser.add_argument("--request", required=True)
    argument_parser.add_argument("--output", required=True)
    args = argument_parser.parse_args(argv)

    try:
        with open(args.request, "r", encoding="utf-8") as handle:
            request = json.load(handle)
    except Exception as error:
        write_json(
            args.output,
            {
                "format": RESULT_FORMAT,
                "version": RESULT_VERSION,
                "status": "error",
                "error": "cannot read analysis request: " + error_message(error),
                "scripts": [],
            },
        )
        return 0

    if (
        not isinstance(request, dict)
        or request.get("format") != REQUEST_FORMAT
        or request.get("version") != REQUEST_VERSION
    ):
        write_json(
            args.output,
            {
                "format": RESULT_FORMAT,
                "version": RESULT_VERSION,
                "status": "error",
                "error": "unsupported analysis request format/version",
                "scripts": [],
            },
        )
        return 0

    try:
        from gdtoolkit.parser import parser as gd_parser
    except Exception as error:
        write_json(
            args.output,
            {
                "format": RESULT_FORMAT,
                "version": RESULT_VERSION,
                "status": "unavailable",
                "error": "gdtoolkit.parser is not importable: " + error_message(error),
                "scripts": [],
            },
        )
        return 0

    analyzer_version: Optional[str] = None
    try:
        from importlib.metadata import version as package_version

        analyzer_version = package_version("gdtoolkit")
    except Exception:
        analyzer_version = None

    project_directory = request.get("projectDirectory")
    scripts = request.get("scripts")
    if not isinstance(project_directory, str) or not isinstance(scripts, list):
        write_json(
            args.output,
            {
                "format": RESULT_FORMAT,
                "version": RESULT_VERSION,
                "status": "error",
                "error": "analysis request is missing projectDirectory or scripts",
                "scripts": [],
            },
        )
        return 0

    results = []
    for relative in scripts:
        if not isinstance(relative, str):
            results.append(
                {
                    "path": "",
                    "status": "failed",
                    "errorKind": "path",
                    "error": "script path must be a string",
                }
            )
            continue
        results.append(analyze_file(gd_parser, project_directory, relative))

    write_json(
        args.output,
        {
            "format": RESULT_FORMAT,
            "version": RESULT_VERSION,
            "status": "ok",
            "analyzerVersion": analyzer_version,
            "error": None,
            "scripts": results,
        },
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
