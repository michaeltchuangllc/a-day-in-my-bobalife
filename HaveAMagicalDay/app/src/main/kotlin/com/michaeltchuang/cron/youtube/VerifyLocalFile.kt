package com.michaeltchuang.cron.youtube

import java.io.File
import kotlin.system.exitProcess

private val EXPECTED_SUFFIX = Regex("""=(\d+-\d+)$""")

/**
 * Verifies the spoken vlog number in local video/audio files.
 * The expected number comes from `path=3-680` or, failing that, from a "Vlog 3-680" in the file name.
 *
 * Run: ./gradlew -q :app:verifyFile --args="/path/vlog.mp4 /path/Vlog 3-680.mp4 /path/clip.mov=3-681"
 */
fun main(args: Array<String>) {
    if (args.isEmpty()) {
        System.err.println("Usage: ./gradlew -q :app:verifyFile --args=\"<file>[=<vol-number>] [<file> ...]\"")
        exitProcess(1)
    }
    val verifier = VlogNumberVerifier()
    val targets =
        args.map { arg ->
            val expectedArg = EXPECTED_SUFFIX.find(arg)?.groupValues?.get(1)
            val file = File(arg.removeSuffix(expectedArg?.let { "=$it" }.orEmpty()))
            val expected = expectedArg ?: VlogNumberVerifier.vlogNumberFromTitle(file.nameWithoutExtension)
            Target(file.name, file.name) {
                check(file.isFile) { "File not found: ${file.path}" }
                verifier.verifyFile(file, expected)
            }
        }
    verifyAndPrint("File", targets)
}
