"""Static safety contract for meshlet compute/graphics root bindings.

This test never creates a D3D12 device and is safe to run on the host.
"""
from pathlib import Path

SOURCE = Path(__file__).resolve().parents[1] / "src" / "dx" / "MeshShaderRenderer.cpp"


def function_body(source: str, signature: str) -> str:
    start = source.index(signature)
    opening = source.index("{", start)
    depth = 0
    for index in range(opening, len(source)):
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return source[opening + 1:index]
    raise AssertionError(f"Unclosed function: {signature}")


def require_order(body: str, *tokens: str) -> None:
    position = -1
    for token in tokens:
        next_position = body.find(token, position + 1)
        assert next_position >= 0, f"Missing {token!r} after offset {position}"
        position = next_position


def main() -> None:
    source = SOURCE.read_text(encoding="utf-8")
    early = function_body(source, "void MeshShaderRenderer::recordEarly")
    late = function_body(source, "void MeshShaderRenderer::recordLate")

    require_order(
        early,
        "setComputeRoots(commandList, frame, 0);",
        "SetPipelineState(selectionPipeline_.Get())",
        "Dispatch(1, 1, 1)",
        "setGraphicsRoots(commandList, frame, 0);",
        "SetPipelineState(pipeline_.Get())",
        "ExecuteIndirect",
    )
    require_order(
        late,
        "setGraphicsRoots(commandList, frame, 1);",
        "SetPipelineState(pipeline_.Get())",
        "ExecuteIndirect",
    )

    compute = function_body(source, "void MeshShaderRenderer::setComputeRoots")
    graphics = function_body(source, "void MeshShaderRenderer::setGraphicsRoots")
    for index in (0, 1):
        assert f"SetComputeRootConstantBufferView({index}," in compute
        assert f"SetGraphicsRootConstantBufferView({index}," in graphics
    for index in range(2, 7):
        assert f"SetComputeRootShaderResourceView({index}," in compute
        assert f"SetGraphicsRootShaderResourceView({index}," in graphics
    for index in (7, 9, 10, 11):
        assert f"SetComputeRootUnorderedAccessView({index}," in compute
        assert f"SetGraphicsRootUnorderedAccessView({index}," in graphics
    assert "SetComputeRootDescriptorTable(8," in compute
    assert "SetGraphicsRootDescriptorTable(8," in graphics
    assert "SetGraphicsRoot" not in compute
    assert "SetComputeRoot" not in graphics
    print("meshlet_root_binding_tests: PASS")


if __name__ == "__main__":
    main()
