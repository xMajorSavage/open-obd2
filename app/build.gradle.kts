import com.android.build.gradle.tasks.MergeSourceSetFolders

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.xmajorsavage.openobd2"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.xmajorsavage.openobd2"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    jvmToolchain(17)
}

// Bundle the community profiles from the repo root into the APK assets (assets/profiles/).
val copyProfiles = tasks.register<Copy>("copyProfiles") {
    from(rootProject.layout.projectDirectory.dir("profiles"))
    into(layout.buildDirectory.dir("generated/profileAssets/profiles"))
}
android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/profileAssets"))
tasks.withType<MergeSourceSetFolders>().configureEach { dependsOn(copyProfiles) }
tasks.matching { it.name.contains("Assets") }.configureEach { dependsOn(copyProfiles) }

dependencies {
    implementation(project(":core:transport"))
    implementation(project(":core:obd-protocol"))
    implementation(project(":core:vehicle-profiles"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}
