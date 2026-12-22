package app.voiceflow.speech

/** Whisper models, quantized ggml files from the whisper.cpp model repository on Hugging Face. */
enum class SpeechModel(
    val id: String,
    val label: String,
    val description: String,
    val fileName: String,
    val sizeBytes: Long,
) {
    BASE("base.en", "Fast", "English only. Quick, feels instant on most phones", "ggml-base.en-q5_1.bin", 59_721_011L),
    SMALL("small.en", "Balanced", "English only. Good accuracy on most phones", "ggml-small.en-q5_1.bin", 190_098_681L),
    TURBO("large-v3-turbo", "Best", "Most accurate. Needs a recent flagship", "ggml-large-v3-turbo-q5_0.bin", 574_041_195L);

    val url: String get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$fileName"

    val sizeLabel: String get() = "${(sizeBytes + 500_000) / 1_000_000} MB"

    companion object {
        val DEFAULT = BASE
        fun fromId(id: String?): SpeechModel = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}
