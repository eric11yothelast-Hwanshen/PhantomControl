plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("pc.mcp.MainKt")
}

dependencies {
    implementation(project(":desktop:core"))
    testImplementation(kotlin("test"))
}
