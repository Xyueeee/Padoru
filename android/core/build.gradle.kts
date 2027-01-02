import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

sourceSets.main { resources.srcDir("../../help") } // The same file as in the PC app.

dependencies {
    compileOnly("org.json:json:20250517") // Android has an older one built in, so only use what that has too.
    testImplementation("org.json:json:20250517")
    testImplementation("junit:junit:4.13.2")
}
