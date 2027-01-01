import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.5.0"
    id("org.jlleitschuh.gradle.ktlint") version "15.0.1"
    application
}

application {
    mainClass.set("com.michaeltchuang.cron.App")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.clikt)
    implementation(libs.algosdk)
    implementation(libs.falcon.signatures.mobile)
    implementation(libs.gson)
    testImplementation(libs.junit)
}

tasks.withType<KotlinJvmCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.add("-opt-in=kotlin.RequiresOptIn")
    }
}

fun buildVersionCode(): Int {
    val df = SimpleDateFormat("yyyyMMddHH")
    df.timeZone = TimeZone.getTimeZone("PST")
    return df.format(Date()).toInt()
}

fun buildVersionString(): String {
    val df = SimpleDateFormat("yyyyMMdd")
    df.timeZone = TimeZone.getTimeZone("PST")
    return df.format(Date())
}

// ./gradlew -q :app:runYoutube --args="@MichaelTChuang 10"
tasks.register<JavaExec>("runYoutube") {
    group = "application"
    description = "Fetch YouTube videos: --args=\"<channelId|@handle> [count]\" (needs YOUTUBE_API_KEY)"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.michaeltchuang.cron.youtube.YouTubeVideoFetcherKt")
}

// ./gradlew -q :app:verifyVlog --args="@MichaelTChuang 10"
tasks.register<JavaExec>("verifyVlog") {
    group = "application"
    description = "Check spoken vlog number matches title: --args=\"<channelId|@handle> [count]\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.michaeltchuang.cron.youtube.VlogNumberVerifierKt")
}

// ./gradlew -q :app:verifyVideo --args="MFv88SkHNiI pP7I-RJbylg"
tasks.register<JavaExec>("verifyVideo") {
    group = "application"
    description = "Verify spoken vlog number vs title for video ids/URLs: --args=\"<videoId|url> ...\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.michaeltchuang.cron.youtube.VerifyVideoByIdKt")
}

// ./gradlew -q :app:verifyCaption --args="VIDEO_ID"
// ./gradlew -q :app:verifyCaption --args="--latest @MichaelTChuang 8"
tasks.register<JavaExec>("verifyCaption") {
    group = "application"
    description = "Verify vlog numbers from captions: --args=\"<videoId|url> ...\" or --args=\"--latest <channel> <count>\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.michaeltchuang.cron.youtube.CaptionNumberVerifierKt")
}

// ./gradlew -q :app:verifyFile --args="\"/path/to/Vlog 3-680.mp4\""
tasks.register<JavaExec>("verifyFile") {
    group = "application"
    description = "Verify spoken vlog number in local files: --args=\"<file>[=3-680] ...\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.michaeltchuang.cron.youtube.VerifyLocalFileKt")
}
