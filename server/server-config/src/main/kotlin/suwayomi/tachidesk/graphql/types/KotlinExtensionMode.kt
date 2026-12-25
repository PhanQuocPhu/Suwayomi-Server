package suwayomi.tachidesk.graphql.types

/** When the Kotlin (JAR) extension of a site that also has a Rust port may run. */
enum class KotlinExtensionMode {
    /** The port runs. The JAR is only loaded when the port fails, and unloaded once it is idle. */
    ON_DEMAND,

    /** No JAR is ever loaded, not even for sites without a port. */
    OFF,

    /** The JAR runs instead of the port. */
    ON,
}
