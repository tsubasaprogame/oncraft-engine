plugins { id("oncraft.kotlin-library") }

dependencies {
    // Deliberately empty: the control model is a pure JVM contract with no
    // Compose, Jackson, net or clock dependency.
}
