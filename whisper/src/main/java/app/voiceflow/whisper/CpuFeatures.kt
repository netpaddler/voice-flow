package app.voiceflow.whisper

import java.io.File

internal object CpuFeatures {

    /** ARMv8.2 dotprod + half-precision NEON, reported by the kernel for every core. */
    fun supportsFastVariant(): Boolean {
        val features = commonFeatures() ?: return false
        return "asimddp" in features && "fphp" in features && "asimdhp" in features
    }

    /**
     * ggml waits for its slowest thread on every op, so use only the faster cores:
     * the cores whose max frequency is above the slowest cluster.
     */
    fun preferredThreadCount(): Int {
        val fromFrequencies = runCatching {
            val freqs = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { cpu ->
                File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq")
                    .takeIf { it.canRead() }?.readText()?.trim()?.toLongOrNull()
            }
            if (freqs.isEmpty()) null else {
                val min = freqs.min()
                val fast = freqs.count { it > min }
                if (fast == 0) freqs.size else fast
            }
        }.getOrNull()
        val guess = fromFrequencies ?: (Runtime.getRuntime().availableProcessors() / 2)
        return guess.coerceIn(2, 6)
    }

    private fun commonFeatures(): Set<String>? = runCatching {
        File("/proc/cpuinfo").readLines()
            .filter { it.startsWith("Features") }
            .map { line -> line.substringAfter(':').trim().split(Regex("\\s+")).toSet() }
            .reduceOrNull { acc, set -> acc intersect set }
    }.getOrNull()
}
