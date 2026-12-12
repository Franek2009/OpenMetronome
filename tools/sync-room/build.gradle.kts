plugins {
    id("com.android.application") version "9.3.3"
    id("com.google.devtools.ksp") version "2.3.12"
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
}

abstract class PrepareModels @javax.inject.Inject constructor(
    private val files: FileSystemOperations,
) : DefaultTask() {
    @get:InputDirectory
    abstract val source: DirectoryProperty
    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        files.sync {
            from(source) {
                include("org/openmetronome/data/ConfigCodec.kt")
                include("org/openmetronome/domain/model/MetronomeConfig.kt")
                include("org/openmetronome/domain/model/SilenceConfig.kt")
                include("org/openmetronome/domain/model/SoundConfig.kt")
                include("org/openmetronome/domain/model/Tempo.kt")
                include("org/openmetronome/domain/model/TempoPercent.kt")
                include("org/openmetronome/domain/model/TimeSignature.kt")
                include("org/openmetronome/domain/model/TrainingConfig.kt")
            }
            into(output)
        }
    }
}

val modelSources = tasks.register<PrepareModels>("copyProductionModels") {
    source.set(layout.projectDirectory.dir("../../app/src/main/kotlin"))
    output.set(layout.buildDirectory.dir("production-models"))
}

androidComponents.onVariants {
    it.sources.kotlin!!.addGeneratedSourceDirectory(modelSources, PrepareModels::output)
}

android {
    namespace = "org.openmetronome.sync.isolated"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "org.openmetronome.sync.isolated"
        minSdk = 26
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation(platform("org.jetbrains.kotlinx:kotlinx-serialization-bom:1.8.1"))
    ksp("androidx.room:room-compiler:2.8.5")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.lifecycle:lifecycle-common:2.11.0")
}
