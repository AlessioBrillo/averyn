package dev.averyn.analysis

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test

/**
 * Not a test of the build: it finds the beats of real recordings that are not in the repository, for the measure of
 * docs/metrics/hrv.md. `AVERYN_ECG_DIR` holds `<name>.<rate>.ecg` files (little-endian float64); the beats are written
 * next to them as `<name>.<rate>.peaks`. Without the variable it does nothing.
 */
class RPeaksOnFilesTest {
    @Test
    fun writesTheBeatsOfTheFilesItIsGiven() {
        val files = System.getenv("AVERYN_ECG_DIR")?.let { File(it).listFiles() } ?: return
        for (file in files.filter { it.extension == "ecg" }) {
            val values = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asDoubleBuffer()
            val ecg = DoubleArray(values.remaining()).also { values.get(it) }
            val rate = file.nameWithoutExtension.substringAfterLast('.').toInt()
            File(file.path.removeSuffix("ecg") + "peaks").writeText(rPeaks(ecg, rate).joinToString("\n"))
        }
    }
}
