import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val moneyNoteSigning = listOf("KEYSTORE", "KEY_ALIAS", "STORE_PASSWORD", "KEY_PASSWORD")
    .associateWith { providers.environmentVariable("MONEYNOTE_$it").orNull }
val moneyNoteSigningEnabled = moneyNoteSigning.values.any { it != null }
if (moneyNoteSigningEnabled) {
    require(moneyNoteSigning.values.all { !it.isNullOrBlank() }) { "MONEYNOTE signing settings are incomplete." }
}

android {
    namespace = "com.heforgor.moneynote"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.heforgor.moneynote"
        minSdk = 26
        targetSdk = 37
        versionCode = providers.gradleProperty("moneyNoteVersionCode").orElse("2").get().toInt()
        versionName = providers.gradleProperty("moneyNoteVersionName").orElse("1.0.0").get()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (moneyNoteSigningEnabled) {
        signingConfigs.create("moneyNoteRelease") {
            storeFile = file(requireNotNull(moneyNoteSigning["KEYSTORE"]))
            keyAlias = moneyNoteSigning["KEY_ALIAS"]
            storePassword = moneyNoteSigning["STORE_PASSWORD"]
            keyPassword = moneyNoteSigning["KEY_PASSWORD"]
        }
    }
    buildTypes {
        release {
            if (moneyNoteSigningEnabled) signingConfig = signingConfigs.getByName("moneyNoteRelease")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
                keepRules {
                    files.add(file("proguard-rules.pro"))
                }
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    buildFeatures {
        compose = true
    }
}

abstract class GenerateLauncherArtwork : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceImage: RegularFileProperty

    @get:OutputDirectory
    abstract val resourceDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val source = requireNotNull(ImageIO.read(sourceImage.get().asFile))
        // Crop inside the red artwork, beyond the rounded corners of the source.
        val crop = source.getSubimage(210, 210, 840, 840)
        // At 4 px/dp, place the crop in the middle 56 dp of the 108 dp adaptive layer.
        val cropSize = 224
        val layerSize = 432
        val inset = (layerSize - cropSize) / 2
        val scaled = BufferedImage(cropSize, cropSize, BufferedImage.TYPE_INT_RGB)
        val graphics = scaled.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.drawImage(crop, 0, 0, cropSize, cropSize, null)
        } finally {
            graphics.dispose()
        }

        // Extend the red edges into the adaptive mask's overscan area.
        val layer = BufferedImage(layerSize, layerSize, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until layerSize) {
            val cropY = (y - inset).coerceIn(0, cropSize - 1)
            for (x in 0 until layerSize) {
                val cropX = (x - inset).coerceIn(0, cropSize - 1)
                layer.setRGB(x, y, scaled.getRGB(cropX, cropY))
            }
        }

        val output = resourceDirectory.file("drawable-xxxhdpi/moneynote_launcher_artwork.png").get().asFile
        output.parentFile.mkdirs()
        check(ImageIO.write(layer, "png", output))
    }
}

val generateLauncherArtwork = tasks.register<GenerateLauncherArtwork>("generateLauncherArtwork") {
    sourceImage.set(rootProject.layout.projectDirectory.file("app_icon.png.png"))
    resourceDirectory.set(layout.buildDirectory.dir("generated/res/launcherArtwork"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(
            generateLauncherArtwork,
            GenerateLauncherArtwork::resourceDirectory
        )
    }
}

ksp {
    arg("room.schemaLocation", layout.projectDirectory.dir("schemas").asFile.absolutePath)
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
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}