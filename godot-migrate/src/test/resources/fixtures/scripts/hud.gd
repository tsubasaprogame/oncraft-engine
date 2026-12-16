extends CanvasLayer

signal score_changed(value: int)

const HUD_SCENE := "res://scenes/hud.tscn"

@export var max_speed: float = 640.0

func update_score(score: int) -> void:
    var label = $"ScoreLabel"
    if label != null:
        label.text = str(score)
    await get_tree().process_frame
