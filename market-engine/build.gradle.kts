plugins { id("oncraft.kotlin-library") }

dependencies {
    api(project(":market-model"))
    api(project(":player-model"))
    // Reputation thresholds (trusted/-80 halo) are part of the pricing rules.
    api(project(":reputation"))
    api(project(":item-model"))
    api(project(":inventory-model"))
    api(project(":core"))
}
