plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.google.services)
}

val recaptchaEnterpriseSiteKey = (System.getenv("RECAPTCHA_ENTERPRISE_SITE_KEY")
    ?: providers.gradleProperty("RECAPTCHA_ENTERPRISE_SITE_KEY").orNull
    ?: "6LeQFB0uAAAAAIsexCQHHH8860V1oYgG3zdqSwEp").replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.aistudio.dieselstationsms.kxmpzq"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aistudio.dieselstationsms.kxmpzq"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "5.0 Pro"
        buildConfigField("String", "RECAPTCHA_ENTERPRISE_SITE_KEY", "\"${recaptchaEnterpriseSiteKey}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        androidResources {
            localeFilters += listOf("ar", "en")
        }

        // مفاتيح AI لا تدخل BuildConfig أو APK. تُضبط وقت التشغيل في تخزين Android Keystore.
    }

    signingConfigs {
        // Release must always use the same persistent keystore.
        // The CI workflow injects these values from GitHub Secrets.
        create("release") {
            val keystorePath = System.getenv("RELEASE_KEYSTORE_PATH")
                ?: providers.gradleProperty("RELEASE_KEYSTORE_PATH").orNull
            val keystorePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                ?: providers.gradleProperty("RELEASE_KEYSTORE_PASSWORD").orNull
            val keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                ?: providers.gradleProperty("RELEASE_KEY_ALIAS").orNull
            val keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
                ?: providers.gradleProperty("RELEASE_KEY_PASSWORD").orNull

            // Debug/test validation must not require production signing secrets.
            // The Release build is guarded below and fails explicitly if they
            // are missing.
            if (!keystorePath.isNullOrBlank() &&
                !keystorePassword.isNullOrBlank() &&
                !keyAlias.isNullOrBlank() &&
                !keyPassword.isNullOrBlank()
            ) {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
    }

    val releaseBuildRequested = gradle.startParameter.taskNames.any {
        it.contains("Release", ignoreCase = true)
    }

    if (releaseBuildRequested) {
        val requiredReleaseSigning = listOf(
            "RELEASE_KEYSTORE_PATH",
            "RELEASE_KEYSTORE_PASSWORD",
            "RELEASE_KEY_ALIAS",
            "RELEASE_KEY_PASSWORD"
        )

        val missingReleaseSigning = requiredReleaseSigning.filter { name ->
            (System.getenv(name) ?: providers.gradleProperty(name).orNull).isNullOrBlank()
        }

        require(missingReleaseSigning.isEmpty()) {
            "Release signing configuration is incomplete. Missing: " +
                missingReleaseSigning.joinToString()
        }

        // Validate the decoded keystore itself before Gradle configures Release signing.
        // This catches a missing, empty, unreadable, or directory-valued path early,
        // without exposing the path's contents or any signing credentials in logs.
        val releaseKeystorePath = System.getenv("RELEASE_KEYSTORE_PATH")
            ?: providers.gradleProperty("RELEASE_KEYSTORE_PATH").orNull
        val releaseKeystoreFile = file(requireNotNull(releaseKeystorePath))
        require(
            releaseKeystoreFile.isFile &&
                releaseKeystoreFile.length() > 0L &&
                releaseKeystoreFile.canRead()
        ) {
            "Release signing keystore is missing, empty, or unreadable. " +
                "Verify RELEASE_KEYSTORE_PATH and the CI keystore decoding step."
        }
    }

    buildTypes {
        release {
            isCrunchPngs = true
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
            buildConfigField("boolean", "DEBUG_MODE", "false")
        }
        debug {
            isMinifyEnabled = false
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "DEBUG_MODE", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=kotlin.RequiresOptIn",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi"
        )
    }

    buildFeatures {
        compose = true
    buildConfig = true
    viewBinding = true
}

    packaging {
        resources {
            excludes += setOf(
                "META-INF/*.kotlin_module",
                "META-INF/*.version",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/LICENSE",
                "META-INF/NOTICE",
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties",
                "DebugProbesKt.bin"
            )
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.jvmArgs("-XX:+TieredCompilation", "-XX:TieredStopAtLevel=1")
                it.testLogging {
                    showStandardStreams = true
                }
            }
        }
    }
}

dependencies {
    // Firebase App Check is used only to attest optional Cloud Run requests.
    // Core station workflows and SQLite remain fully local/offline.
    implementation(platform(libs.firebase.bom))
    implementation("com.google.firebase:firebase-appcheck-recaptcha")
    // Debug provider is packaged only in the Debug variant, never in Release.
    debugImplementation("com.google.firebase:firebase-appcheck-debug")

    // Compose BOM
    implementation(platform(libs.androidx.compose.bom))

    // Core Android
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Compose UI
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Network
    implementation(libs.retrofit)
    implementation(libs.okhttp)
    implementation(libs.logging.interceptor)

    // Coroutines (موحدة عبر libs)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)

    // Serialization
    implementation(libs.kotlinx.serialization.json)

    // WorkManager
    implementation(libs.androidx.work)

    // Biometric
    implementation("androidx.biometric:biometric:1.1.0")

    // Security
    implementation(libs.androidx.security.crypto)
    implementation("com.scottyab:rootbeer-lib:0.1.0")

    // ═══════════════════════════════════════════════════════════
    // ❌ تم إزالة NanoHTTPD لأنه لم يعد مستخدماً
    //    (تم تعطيل الخادم المحلي نهائياً)
    // ═══════════════════════════════════════════════════════════
    // implementation(libs.nanohttpd)

    // Material Components
    implementation("com.google.android.material:material:1.12.0")

    // QR Code Scanning (ZXing)
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    // Gemini AI
    implementation("com.google.ai.client.generativeai:generativeai:0.9.0")
// Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation("androidx.work:work-testing:2.9.1")
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(libs.androidx.core)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.runner)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    // Robolectric downloads instrumented Android SDK jars at test runtime.
    // Gradle systemProp values are not automatically forwarded to test workers,
    // so configure the repository URL on every JVM test process explicitly.
    systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")

    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }

    // Emit the actual aggregate from the JUnit XML produced by Gradle.
    // This prevents guessed or hand-entered test counts from being reported.
    val taskNameForXmlSummary = name
    if (taskNameForXmlSummary == "testDebugUnitTest") {
        val junitXmlDirectory = layout.buildDirectory.dir("test-results/" + taskNameForXmlSummary)
        val summaryFile = layout.buildDirectory.file("reports/" + taskNameForXmlSummary + "-xml-summary.json")
        doLast {
            val xmlDirectory = junitXmlDirectory.get().asFile
            val xmlFiles = xmlDirectory.walkTopDown()
                .filter { it.isFile && it.extension.equals("xml", ignoreCase = true) }
                .toList()
            if (xmlFiles.isEmpty()) {
                throw org.gradle.api.GradleException("No JUnit XML files were produced under " + xmlDirectory)
            }

            fun xmlCount(attributes: String, attribute: String, file: File): Int =
                Regex("\\b" + attribute + "=\"(\\d+)\"").find(attributes)?.groupValues?.get(1)?.toInt()
                    ?: throw org.gradle.api.GradleException("Missing '" + attribute + "' count in JUnit XML file: " + file)

            var tests = 0
            var failures = 0
            var errors = 0
            var skipped = 0
            xmlFiles.forEach { xmlFile ->
                val xml = xmlFile.readText(Charsets.UTF_8)
                val root = Regex("<testsuite\\b([^>]*)>").find(xml)
                    ?: throw org.gradle.api.GradleException("JUnit XML has no <testsuite> root: " + xmlFile)
                val attributes = root.groupValues[1]
                tests += xmlCount(attributes, "tests", xmlFile)
                failures += xmlCount(attributes, "failures", xmlFile)
                errors += xmlCount(attributes, "errors", xmlFile)
                skipped += xmlCount(attributes, "skipped", xmlFile)
            }
            val passed = tests - failures - errors - skipped
            val summary = listOf(
                "{",
                "  \"task\": \"" + taskNameForXmlSummary + "\",",
                "  \"source\": \"Gradle JUnit XML\",",
                "  \"xml_files\": " + xmlFiles.size + ",",
                "  \"tests\": " + tests + ",",
                "  \"passed\": " + passed + ",",
                "  \"failed\": " + (failures + errors) + ",",
                "  \"skipped\": " + skipped,
                "}"
            ).joinToString(separator = "\n", postfix = "\n")
            val output = summaryFile.get().asFile
            output.parentFile.mkdirs()
            output.writeText(summary, Charsets.UTF_8)
            println("GRADLE_XML_TEST_SUMMARY tests=" + tests + " passed=" + passed +
                " failed=" + (failures + errors) + " skipped=" + skipped +
                " xml_files=" + xmlFiles.size + " report=" + output.path)
        }
    }
}

configurations.all {
    resolutionStrategy {
        force("com.squareup.okhttp3:okhttp:4.10.0")
        force("com.squareup.okio:okio:3.0.0")
        force("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
        force("androidx.core:core-ktx:1.15.0")
        // تثبيت إصدارات كوروتينات موحدة عبر libs
        force("org.jetbrains.kotlinx:kotlinx-coroutines-android:${libs.versions.kotlinxCoroutinesAndroid.get()}")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core:${libs.versions.kotlinxCoroutinesCore.get()}")
    }
}


// ============================================================
//  مهمة فحص أمني – تمنع رفع المفاتيح الحساسة
// ============================================================
tasks.register<Exec>("securityCheck") {
    group = "verification"
    description = "Check source tree for embedded AI secrets"
    commandLine(
        "bash", "-lc",
        "if grep -RInE '(sk-[A-Za-z0-9]{20,}|AIza[0-9A-Za-z_-]{20,})' src; then exit 1; else exit 0; fi"
    )
}
