import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import com.android.build.api.variant.impl.VariantOutputImpl

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val appVersionName = "0.3.0"

android {
    namespace = "jp.utye.macawpost"
    compileSdk = 35

    defaultConfig {
        applicationId = "jp.utye.macawpost"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = appVersionName
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

androidComponents {
    onVariants { variant ->
        val buildType = variant.buildType
        val timestampPattern = if (buildType == "debug") "yyyyMMddHHmm" else "yyyyMMdd"
        val timestamp = ZonedDateTime.now(ZoneId.of("Asia/Tokyo"))
            .format(DateTimeFormatter.ofPattern(timestampPattern))

        variant.outputs.forEach { output ->
            (output as VariantOutputImpl).outputFileName.set(
                "macawpost-${output.versionName.get()}-$buildType-$timestamp.apk"
            )
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.hierynomus:smbj:0.13.0")

    testImplementation("junit:junit:4.13.2")
}
