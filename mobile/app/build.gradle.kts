import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}


val productionApiUrl = providers.gradleProperty("auditkm.api.production")
    .orElse(providers.environmentVariable("AUDITKM_API_PRODUCTION"))
    .orElse("").map { it.trim().trimEnd('/') }.get()

fun apiString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.meloadryan.auditkm"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.meloadryan.auditkm"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            buildConfigField("String", "API_BASE_URL", apiString("http://127.0.0.1:8000"))
        }
        create("cloud") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".cloud"
            versionNameSuffix = "-teste"
            matchingFallbacks += listOf("debug")
            buildConfigField("String", "API_BASE_URL", apiString(productionApiUrl))
        }
        release {
            buildConfigField("String", "API_BASE_URL", apiString(productionApiUrl))
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

val validateRemoteApi by tasks.registering {
    val configuredUrl = productionApiUrl
    inputs.property("apiUrl", configuredUrl)
    doLast {
        val uri = runCatching { URI(configuredUrl) }.getOrNull()
        val host = uri?.host.orEmpty().lowercase()
        require(uri != null && uri.scheme == "https" && host.contains('.') &&
            host != "127.0.0.1" && host != "localhost" && !host.endsWith(".localhost") &&
            !host.endsWith(".internal") && !host.endsWith(".invalid") &&
            !host.endsWith(".example") && uri.userInfo == null &&
            uri.query == null && uri.fragment == null && uri.path.orEmpty().isEmpty()) {
            "Configure auditkm.api.production com a origem HTTPS real da API, sem /api, usuario, senha ou parametros."
        }
    }
}
tasks.configureEach {
    if (name == "preCloudBuild" || name == "preReleaseBuild") {
        dependsOn(validateRemoteApi)
    }
}
