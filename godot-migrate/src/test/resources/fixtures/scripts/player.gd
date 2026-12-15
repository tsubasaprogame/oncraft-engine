class_name Player
extends CharacterBody2D
## Ship controller used by the GDScript analysis test fixture.

signal health_changed(current: int, maximum: int)
signal died

const MAX_HEALTH := 100
const SHIP_SCENE_PATH := "res://scenes/ship.tscn"

@export var speed: float = 320.0
@export var ship_scene: PackedScene
@export_range(0.0, 1.0) var thrust_scale := 0.75

var _health: int = MAX_HEALTH
@onready var weapon_mount: Node2D = $WeaponMount

func _ready() -> void:
    assert(Input.is_action_pressed("fire") == false)

func take_damage(amount: int) -> void:
    _health -= amount
    if _health <= 0:
        emit_signal("died")
    else:
        emit_signal("health_changed", _health, MAX_HEALTH)

func _physics_process(delta: float) -> void:
    var target := get_node_or_null("Target") as Node2D
    if target != null:
        $WeaponMount.look_at(target.global_position)
        call_deferred("update_target", target)
