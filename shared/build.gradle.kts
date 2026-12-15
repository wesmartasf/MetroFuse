@file:Suppress("UnstableApiUsage")

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.ksp)
}

compose {
    dependencyCompatibility {
        exclude("io.coil-kt.coil3")
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose_compiler_config.conf"))
}

abstract class VerifyIosKuromojiPackagingTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val resourceDirectory: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val xcodeProject: RegularFileProperty

    @TaskAction
    fun verifyPackaging() {
        val resources = resourceDirectory.get().asFile
        val engine = File(resources, "kuromoji.js")
        val bootstrap = File(resources, "kuromoji-bootstrap.js")

        fun sha256(file: File): String =
            MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") {
                (it.toInt() and 0xff).toString(16).padStart(2, '0')
            }

        check(sha256(engine) == "ab0ac10f1c4a9b5e246e63e57b04ba14d3a6148cd7e8d62cb97a960d4f85a3e6")
        check(sha256(bootstrap) == "3a2f75400ef6f04301408701c2a2dbe23e614561df4aea3ab36504e9cca4ceb9")
        check(File(resources, "kuromoji-LICENSE-2.0.txt").isFile)
        check(File(resources, "kuromoji-NOTICE.txt").isFile)
        check(resources.listFiles().orEmpty().none { it.name.endsWith(".dat.gz") })
        val project = xcodeProject.get().asFile.readText()
        check(
            listOf(
                "kuromoji.js in Resources",
                "kuromoji-bootstrap.js in Resources",
                "kuromoji-LICENSE-2.0.txt in Resources",
                "kuromoji-NOTICE.txt in Resources",
            ).all { it in project },
        )
    }
}

val verifyIosKuromojiPackaging =
    tasks.register<VerifyIosKuromojiPackagingTask>("verifyIosKuromojiPackaging") {
        resourceDirectory.set(layout.projectDirectory.dir("src/iosMain/resources"))
        xcodeProject.set(layout.projectDirectory.file("../iosApp/iosApp.xcodeproj/project.pbxproj"))
    }

val runPackagingVerification = providers.gradleProperty("metrolist.verifyPackaging").map(String::toBooleanStrict).getOrElse(true)
tasks.matching { it.name.startsWith("compileKotlinIos") }.configureEach {
    if (runPackagingVerification) dependsOn(verifyIosKuromojiPackaging)
}

tasks.named("check") {
    dependsOn(verifyIosKuromojiPackaging)
}

abstract class GenerateRoomMigrationTestSchemas : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val schemaDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val output = outputDirectory.file("com/metrolist/shared/db/HistoricalRoomSchemas.kt").get().asFile
        output.parentFile.mkdirs()
        output.writeText(
            buildString {
                appendLine("package com.metrolist.shared.db")
                appendLine("import kotlin.io.encoding.Base64")
                appendLine("internal fun historicalRoomSchema(version: Int): String = when (version) {")
                schemaDirectory
                    .get()
                    .asFile
                    .listFiles()
                    .orEmpty()
                    .filter { it.extension == "json" }
                    .sortedBy { it.nameWithoutExtension.toInt() }
                    .forEach { schema ->
                        val encoded = Base64.getEncoder().encodeToString(schema.readLines().joinToString("") { it.trim() }.toByteArray())
                        appendLine("${schema.nameWithoutExtension} -> Base64.decode(\"$encoded\").decodeToString()")
                    }
                appendLine("else -> error(\"No exported Room schema for version \" + version)")
                appendLine("}")
            },
        )
    }
}

val generateRoomMigrationTestSchemas =
    tasks.register<GenerateRoomMigrationTestSchemas>("generateRoomMigrationTestSchemas") {
        schemaDirectory.set(layout.projectDirectory.dir("schemas/com.metrolist.shared.db.MusicDatabase"))
        outputDirectory.set(layout.buildDirectory.dir("generated/source/roomMigrationTest/kotlin"))
    }

abstract class GenerateOpusTestFixture : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val fixture: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val destination = outputDirectory.file("com/metrolist/shared/playback/opus/OpusTestFixture.kt").get().asFile
        destination.parentFile.mkdirs()
        val encoded = Base64.getEncoder().encodeToString(fixture.get().asFile.readBytes())
        destination.writeText(
            "package com.metrolist.shared.playback.opus\n" +
                "import kotlin.io.encoding.Base64\n" +
                "internal fun opusWebmFixture(): ByteArray = Base64.decode(\"$encoded\")\n",
        )
    }
}

val generateOpusTestFixture =
    tasks.register<GenerateOpusTestFixture>("generateOpusTestFixture") {
        fixture.set(layout.projectDirectory.file("src/commonTest/fixtures/opus-251.webm"))
        outputDirectory.set(layout.buildDirectory.dir("generated/opusTestFixture"))
    }

val appVersion = providers.gradleProperty("appVersion").get()
val innerTubeXVersion = providers.gradleProperty("innerTubeXVersion").get()
val bundledLanguageTags =
    file("src/commonMain/composeResources")
        .listFiles()
        .orEmpty()
        .asSequence()
        .filter { it.isDirectory && it.name.startsWith("values-") && it.name != "values-xml" }
        .map { directory ->
            val qualifier = directory.name.removePrefix("values-")
            val languageTag =
                if (qualifier.startsWith("b+")) {
                    qualifier.removePrefix("b+").replace('+', '-')
                } else {
                    qualifier.replace(Regex("-r(?=[A-Z]{2}(?:$|-))"), "-")
                }
            Locale.forLanguageTag(languageTag).toLanguageTag()
        }.filter { it.isNotBlank() && it != "und" }
        .distinct()
        .sorted()
        .toList()

kotlin {
    listOf(
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach { iosTarget ->
        iosTarget.compilations.getByName("main").cinterops.create("playbackObservation") {
            definitionFile.set(project.file("src/iosMain/cinterop/playbackObservation.def"))
        }
        iosTarget.binaries.framework {
            baseName = "Shared"
            isStatic = true
            freeCompilerArgs += "-Xadd-light-debug=enable"
        }
    }

    applyDefaultHierarchyTemplate()

    sourceSets {
        all {
            languageSettings.optIn("kotlin.RequiresOptIn")
            languageSettings.optIn("kotlin.ExperimentalStdlibApi")
        }
        getByName("commonMain") {
            dependencies {
                api("com.github.MetrolistGroup.innertubex:innertubex:$innerTubeXVersion")
                api(libs.runtime)
                api(libs.foundation)
                api(libs.androidx.navigationevent.compose)
                api(libs.material3)
                api(libs.material3.adaptive)
                api(libs.material3.adaptive.navigation.suite)
                api(libs.components.resources)
                implementation(libs.ui.tooling.preview)
                implementation(libs.compose.reorderable)
                implementation(libs.swipe)
                api(libs.markdown.renderer)
                implementation(libs.markdown.renderer.m3)
                implementation(libs.markdown.renderer.coil3)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.client.encoding)
                implementation(libs.ktor.client.websockets)
                implementation(libs.ktor.serialization.json)

                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.datetime)

                implementation(libs.datastore)

                implementation(libs.room.runtime)

                implementation(libs.koin.core)

                api(libs.androidx.navigation3.runtime)

                api(libs.multiplatform.settings)
                implementation(libs.multiplatform.settings.datastore)

                implementation(libs.materialKolor)

                api(libs.shimmer)

                implementation("io.coil-kt.coil3:coil-compose:${libs.versions.coil.get()}") {
                    exclude(group = "org.jetbrains.skiko", module = "skiko")
                }
                implementation("io.coil-kt.coil3:coil-network-core:${libs.versions.coil.get()}")
            }
        }
        getByName("commonTest") {
            kotlin.srcDir(generateRoomMigrationTestSchemas)
            kotlin.srcDir(generateOpusTestFixture)
            dependencies {
                implementation(kotlin("test"))
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${libs.versions.kotlinxCoroutines.get()}")
                implementation(libs.ktor.client.mock)
                implementation(libs.multiplatform.settings.test)
            }
        }
        getByName("iosMain") {
            dependencies {
                implementation("io.coil-kt.coil3:coil-network-ktor3:${libs.versions.coil.get()}") {
                    exclude(group = "org.jetbrains.skiko", module = "skiko")
                }
                implementation(libs.ktor.client.darwin)
                implementation(libs.sqlite.bundled)
                implementation("no.synth:kmp-zip:2.1.0")
            }
        }
    }

    targets.all {
        compilations.all {
            compileTaskProvider.configure {
                compilerOptions {
                    freeCompilerArgs.add("-Xexpect-actual-classes")
                }
            }
        }
    }
}

val prepareComposeResourceAliases =
    tasks.register<Sync>("prepareComposeResourceAliases") {
        val catalog = layout.projectDirectory.dir("src/commonMain/composeResources")
        from(catalog)
        mapOf("in" to "id", "iw" to "he").forEach { (legacy, modern) ->
            from(catalog.dir("values-$legacy")) { into("values-$modern") }
        }
        into(layout.buildDirectory.dir("generated/composeResourceAliases"))
    }

compose.resources {
    packageOfResClass = "com.metrolist.shared.generated.resources"
    publicResClass = true
    customDirectory("commonMain", layout.dir(prepareComposeResourceAliases.map { it.destinationDir }))
}

tasks.matching { it.name == "generateResourceAccessorsForCommonMain" }.configureEach {
    outputs.cacheIf { true }
}

val localPropertiesFile = rootProject.file("local.properties")
val localProperties = Properties()
if (localPropertiesFile.exists()) {
    localPropertiesFile.inputStream().use { localProperties.load(it) }
}

val generateBuildConfig =
    tasks.register("generateBuildConfig") {
        val outputDir =
            layout.buildDirectory
                .dir("generated/source/config/main/kotlin")
                .get()
                .asFile

        inputs.files(localPropertiesFile)

        val lastFmKey =
            providers
                .gradleProperty("LASTFM_API_KEY")
                .filter { it.isNotEmpty() }
                .orElse(providers.environmentVariable("LASTFM_API_KEY").filter { it.isNotEmpty() })
                .orElse(providers.provider { localProperties.getProperty("LASTFM_API_KEY").orEmpty() }.filter { it.isNotEmpty() })
                .orElse(providers.provider { "" })
                .get()
                .trim()
        val lastFmSecret =
            providers
                .gradleProperty("LASTFM_SECRET")
                .filter { it.isNotEmpty() }
                .orElse(providers.environmentVariable("LASTFM_SECRET").filter { it.isNotEmpty() })
                .orElse(providers.provider { localProperties.getProperty("LASTFM_SECRET").orEmpty() }.filter { it.isNotEmpty() })
                .orElse(providers.provider { "" })
                .get()
                .trim()
        val isReleaseTask =
            gradle.startParameter.taskNames.any { name ->
                name.contains("Release", ignoreCase = true) ||
                    name.contains("Benchmark", ignoreCase = true) ||
                    (name.contains("package", ignoreCase = true) && !name.contains("Debug", ignoreCase = true)) ||
                    name.contains("Distributable", ignoreCase = true)
            }
        // METROFUSE_DEBUG lets fast (unoptimized) IPA builds keep release behaviour.
        val metrolistDebugProp =
            providers
                .gradleProperty("metrolist.debug")
                .orElse(providers.environmentVariable("METROFUSE_DEBUG"))
                .orNull
                ?.toBooleanStrictOrNull()
        val xcodeDebug =
            providers
                .environmentVariable("CONFIGURATION")
                .orNull
                ?.let { !it.equals("Release", ignoreCase = true) }
        val debugValue: Boolean = metrolistDebugProp ?: xcodeDebug ?: !isReleaseTask
        val lyprioBaseUrl =
            providers
                .gradleProperty("LYPRIO_BASE_URL")
                .filter { it.isNotEmpty() }
                .orElse(providers.environmentVariable("LYPRIO_BASE_URL").filter { it.isNotEmpty() })
                .orElse(providers.provider { localProperties.getProperty("LYPRIO_BASE_URL").orEmpty() }.filter { it.isNotEmpty() })
                .orElse(providers.provider { "" })
                .get()
                .trim()
        val lyprioHmacKey =
            providers
                .gradleProperty("LYPRIO_HMAC_KEY")
                .filter { it.isNotEmpty() }
                .orElse(providers.environmentVariable("LYPRIO_HMAC_KEY").filter { it.isNotEmpty() })
                .orElse(providers.provider { localProperties.getProperty("LYPRIO_HMAC_KEY").orEmpty() }.filter { it.isNotEmpty() })
                .orElse(providers.provider { "" })
                .get()
                .trim()
        require(lyprioBaseUrl.isBlank() == lyprioHmacKey.isBlank()) {
            "LYPRIO_BASE_URL and LYPRIO_HMAC_KEY must be configured together"
        }
        if (lyprioBaseUrl.isNotBlank()) {
            val uri = URI(lyprioBaseUrl)
            require(
                !uri.host.isNullOrBlank() &&
                    uri.rawUserInfo == null &&
                    uri.rawQuery == null &&
                    uri.rawFragment == null &&
                    (
                        (uri.scheme == "https" && (uri.port == -1 || uri.port == 443)) ||
                            (debugValue && uri.scheme == "http")
                    ),
            ) { "LYPRIO_BASE_URL must use HTTPS on port 443; HTTP is allowed only in debug builds" }
            require(Base64.getDecoder().decode(lyprioHmacKey).size == 32) {
                "LYPRIO_HMAC_KEY must be a base64-encoded 32-byte key"
            }
        }
        inputs.property("lastFmKey", lastFmKey)
        inputs.property("lastFmSecret", lastFmSecret)
        inputs.property("lyprioBaseUrl", lyprioBaseUrl)
        inputs.property("lyprioHmacKey", lyprioHmacKey)
        val spicyLyricsClientKey =
            providers
                .gradleProperty("SPICY_LYRICS_CLIENT_KEY")
                .orElse(providers.environmentVariable("SPICY_LYRICS_CLIENT_KEY"))
                .orElse(providers.provider { localProperties.getProperty("SPICY_LYRICS_CLIENT_KEY").orEmpty() })
                .get()
                .trim()
        require(spicyLyricsClientKey.isEmpty() || spicyLyricsClientKey.matches(Regex("sl_pk_[A-Za-z0-9_-]+"))) {
            "SPICY_LYRICS_CLIENT_KEY must be a publishable Spicy Lyrics key"
        }
        inputs.property("spicyLyricsClientKey", spicyLyricsClientKey)
        val sourceRevision =
            providers
                .gradleProperty("metrolist.sourceRevision")
                .orElse(providers.environmentVariable("GITHUB_SHA"))
                .map(String::trim)
                .filter { it.matches(Regex("[0-9a-fA-F]{40}")) }
                .orElse("")
                .get()
        inputs.property("appVersion", appVersion)
        inputs.property("appName", rootProject.extra["appName"])
        inputs.property("discordAppId", providers.gradleProperty("discordAppId").get().toLong())
        inputs.property("sourceRevision", sourceRevision)
        val sentryDsn =
            providers
                .environmentVariable("SENTRY_DSN")
                .map(String::trim)
                .orElse("")
                .get()
        require(sentryDsn.isEmpty() || sentryDsn.matches(Regex("https://[A-Za-z0-9]+@[A-Za-z0-9.-]+(?::[0-9]+)?/[0-9]+"))) {
            "SENTRY_DSN must be an HTTPS Sentry project DSN"
        }
        inputs.property("sentryDsn", sentryDsn)
        inputs.property("bundledLanguageTags", bundledLanguageTags.joinToString(","))

        inputs.property("debug", debugValue)

        outputs.dir(outputDir)
        outputs.cacheIf { false }

        doLast {
            val configFile = outputDir.resolve("com/metrolist/shared/BuildConfig.kt")
            configFile.parentFile.mkdirs()
            configFile.writeText(
                """
                package com.metrolist.shared

                import kotlin.experimental.ExperimentalObjCRefinement
                import kotlin.native.HiddenFromObjC

                @OptIn(ExperimentalObjCRefinement::class)
                @HiddenFromObjC
                object BuildConfig {
                    const val DISCORD_APP_ID = ${inputs.properties["discordAppId"]}L
                    const val LASTFM_API_KEY = "${inputs.properties["lastFmKey"]}"
                    const val LASTFM_SECRET = "${inputs.properties["lastFmSecret"]}"
                    const val LYPRIO_BASE_URL = "${inputs.properties["lyprioBaseUrl"]}"
                    const val LYPRIO_HMAC_KEY = "${inputs.properties["lyprioHmacKey"]}"
                    const val SPICY_LYRICS_CLIENT_KEY = "${inputs.properties["spicyLyricsClientKey"]}"
                    const val APP_VERSION = "${inputs.properties["appVersion"]}"
                    const val APP_NAME = "${inputs.properties["appName"]}"
                    const val SOURCE_REVISION = "${inputs.properties["sourceRevision"]}"
                    const val SENTRY_DSN = "${inputs.properties["sentryDsn"]}"
                    const val BUNDLED_LANGUAGE_TAGS = "${inputs.properties["bundledLanguageTags"]}"
                    const val DEBUG = ${inputs.properties["debug"]}
                }
                """.trimIndent(),
            )
        }
    }

kotlin {
    sourceSets {
        getByName("commonMain") {
            kotlin.srcDir(generateBuildConfig)
        }
    }
}

dependencies {
    add("kspIosArm64", libs.room.compiler)
    add("kspIosSimulatorArm64", libs.room.compiler)
}

class RoomSchemaArgProvider(
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val schemaDirectory: File,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> {
        // Room resolves relative paths against the process directory; KSP rejects whitespace in options.
        val path = schemaDirectory.relativeTo(File(System.getProperty("user.dir"))).invariantSeparatorsPath
        return listOf("room.schemaLocation=$path")
    }
}

ksp {
    arg(RoomSchemaArgProvider(layout.projectDirectory.dir("schemas").asFile))
}

tasks.withType<KotlinNativeSimulatorTest>().configureEach {
    // AVFoundation needs the media services of a booted simulator.
    standalone.set(false)
    testLogging.exceptionFormat = TestExceptionFormat.FULL
}
