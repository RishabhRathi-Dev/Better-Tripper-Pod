import com.android.build.api.artifact.ArtifactTransformationRequest
import com.android.build.api.artifact.SingleArtifact
import groovy.json.JsonOutput
import groovy.json.JsonSlurper

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

android {
    namespace = "dev.bettertripperpod"
    compileSdk = 36
    buildToolsVersion = "35.0.0"

    buildFeatures {
        compose = true
    }

    lint {
        warningsAsErrors = true
        lintConfig = rootProject.file("lint.xml")
        textReport = true
    }

    defaultConfig {
        // Private resource namespace inside Maps. Only the transformed APK is installed.
        applicationId = "dev.bettertripperpod.payload"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    androidResources { additionalParameters += listOf("--package-id", "0x80") }

    buildTypes {
        debug {
            signingConfig = null
        }
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Keep the unsigned Pod archive in intermediates. The only published APK is
// the signed Maps host containing the isolated Pod code and resources.
abstract class AssembleMaps : DefaultTask() {
    @get:InputDirectory abstract val payloadDir: DirectoryProperty
    @get:OutputDirectory abstract val apkDir: DirectoryProperty
    @get:Input abstract val buildType: Property<String>
    @get:Input abstract val python: Property<String>
    @get:InputFile abstract val assembler: RegularFileProperty
    @get:Internal abstract val transform: Property<ArtifactTransformationRequest<AssembleMaps>>
    @get:Inject abstract val exec: ExecOperations

    @TaskAction fun assemble() {
        transform.get().submit(this) { payload ->
            val output = apkDir.file("app-${buildType.get()}.apk").get().asFile
            exec.exec {
                commandLine(python.get(), "-B", assembler.get(), buildType.get(), payload.outputFile, output)
            }
            output
        }
    }

    // AGP copies the input's identity and external ART profile list by default.
    // Publish the installed package/version and only files shipped beside it.
    fun updateListing() {
        val listing = apkDir.file("output-metadata.json").get().asFile
        val provenance = apkDir.file("app-${buildType.get()}.provenance.json").get().asFile
        val report = JsonSlurper().parse(provenance) as Map<*, *>
        val host = (report["baseline_compatibility"] as Map<*, *>)["observed"] as Map<*, *>
        val metadata = JsonSlurper().parse(listing) as Map<*, *>
        val apk = (metadata["elements"] as List<*>).single() as Map<*, *>
        val installed = apk + mapOf("versionCode" to host["version_code"], "versionName" to host["version_name"])
        val updated = metadata - "baselineProfiles" + mapOf("applicationId" to host["package"], "elements" to listOf(installed))
        listing.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(updated)) + "\n")
    }
}

androidComponents.onVariants { variant ->
    val assembleMaps = tasks.register<AssembleMaps>("assembleMaps${variant.name.replaceFirstChar { it.uppercase() }}") {
        buildType.set(variant.name)
        python.set(providers.gradleProperty("python").orElse("python"))
        assembler.set(rootProject.layout.projectDirectory.file("tools/maps_embed/assemble.py"))
        // Recheck the local host, tool hashes and signing material on every assembly.
        outputs.upToDateWhen { false }
    }
    val request = variant.artifacts.use(assembleMaps)
        .wiredWithDirectories(AssembleMaps::payloadDir, AssembleMaps::apkDir)
        .toTransformMany(SingleArtifact.APK)
    assembleMaps.configure {
        transform.set(request)
        doLast { updateListing() }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.11.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
}
