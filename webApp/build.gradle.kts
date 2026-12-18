import org.jetbrains.kotlin.gradle.tasks.AbstractKotlinCompile

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    ktlint
}

val computedVersionName: String = rootProject.extra["computedVersionName"] as String
val computedVersionCode: Int = rootProject.extra["computedVersionCode"] as Int

group = "dev.jfronny.zerointerest"
version = computedVersionName

kotlin {
    js {
        browser()
        binaries.executable()
        useEsModules()
    }

    wasmJs {
        browser()
        binaries.executable()
        useEsModules()
    }

    sourceSets {
        webMain.dependencies {
            implementation(projects.shared)
            implementation(libs.navigation3.browser)
            npm("copy-webpack-plugin", libs.versions.copyWebpackPlugin.get())
            npm("@js-joda/timezone", libs.versions.jsJoda.get())
            npm("sqlite-web-worker", layout.projectDirectory.dir("sqlite-web-worker").asFile)
        }
    }
}

tasks {
    withType<AbstractKotlinCompile<*>> { dependsOn(ktlintFormat) }
}
