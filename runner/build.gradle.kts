plugins {
    kotlin("jvm")
    application
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation("org.json:json:20231013")
}

// Reuse the real agent + llm code from the app module (pure JVM, no Android).
sourceSets["main"].kotlin.apply {
    srcDir("../app/src/main/java/com/boox/agent/agent")
    srcDir("../app/src/main/java/com/boox/agent/llm")
    srcDir("../app/src/main/java/com/boox/agent/config")
    filter.exclude("**/Settings.kt") // uses android.content.Context
}

application {
    mainClass.set("com.boox.agent.runner.MainKt")
}
