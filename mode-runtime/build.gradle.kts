plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":core"))
    api(project(":ecs-core"))
    api(project(":event"))
    api(project(":engine-core"))
}
