plugins { id("oncraft.jackson-library") }

dependencies {
    api(project(":core"))
    api(project(":entity-model"))
    // INVENTORY-ROADMAP phase 1: ModuleBlueprint.modifiers uses StatModifier/StatOp.
    api(project(":stat"))
}
