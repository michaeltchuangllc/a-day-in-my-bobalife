import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.10"
    id("org.jlleitschuh.gradle.ktlint") version "13.1.0"
    application
}

application {
    mainClass.set("com.michaeltchuang.cron.App")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.algokit.composer)
    implementation(libs.algokit.crypto)
    implementation(libs.algokit.transact)
    implementation(libs.clikt)
    implementation(libs.jna)
    implementation(libs.json)

    testImplementation(libs.junit)
}

tasks.withType<KotlinJvmCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.add("-opt-in=kotlin.RequiresOptIn")
    }
}

tasks.test {
    // Testnet tests send a new transaction each time, so never reuse a previous result for them.
    val testnetTests = providers.environmentVariable("TESTNET_TESTS").orElse("false")
    inputs.property("testnetTests", testnetTests)
    outputs.upToDateWhen { testnetTests.get() != "true" }
    // Show the transaction's explorer link in the terminal.
    testLogging.showStandardStreams = testnetTests.get() == "true"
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
