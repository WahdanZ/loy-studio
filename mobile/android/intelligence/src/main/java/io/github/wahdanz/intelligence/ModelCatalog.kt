package io.github.wahdanz.intelligence

/** Single downloadable file belonging to an AI model package. */
data class ModelFileSpec(
    val fileName: String,
    val url: String,
    val sizeBytes: Long,
    /** Expected SHA-256 hex string (lowercase), or null if verified by size/non-empty only. */
    val sha256: String? = null,
)

enum class ModelKind { VAD, WHISPER_ASR, NEMO_TRANSDUCER, OMNILINGUAL_CTC }

/** Declarative catalog entry for an on-device AI model. Models are downloaded on demand, never bundled in APK. */
data class ModelSpec(
    val id: String,
    val name: String,
    val kind: ModelKind,
    val profile: PerformanceProfile?,
    val languagesSummary: String,
    val license: String,
    val estimatedRamMb: Int,
    val description: String,
    val files: List<ModelFileSpec>,
    val encoderFile: String = "",
    val decoderFile: String = "",
    val joinerFile: String = "",
    val tokensFile: String = "",
    val singleModelFile: String = "",
) {
    val totalSizeBytes: Long get() = files.sumOf { it.sizeBytes }
    val totalSizeMb: Int get() = ((totalSizeBytes + 524_288L) / 1_048_576L).toInt()
}

/**
 * Curated catalog of verified MIT-licensed ONNX models compatible with Sherpa-ONNX v2.0.3.
 * All SHA-256 hashes for Whisper int8 ONNX files are verified from HuggingFace LFS metadata.
 */
object ModelCatalog {
    const val SILERO_VAD_ID = "silero-vad"
    const val DEFAULT_ASR_MODEL_ID = "whisper-base"

    val sileroVad = ModelSpec(
        id = SILERO_VAD_ID,
        name = "Silero VAD v5",
        kind = ModelKind.VAD,
        profile = null,
        languagesSummary = "Language-agnostic",
        license = "MIT",
        estimatedRamMb = 12,
        description = "Voice activity detector that segments speech and prevents silence hallucinations.",
        files = listOf(
            ModelFileSpec(
                fileName = "silero_vad.onnx",
                url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
                sizeBytes = 643_854L,
                sha256 = null,
            ),
        ),
        singleModelFile = "silero_vad.onnx",
    )

    val whisperTiny = ModelSpec(
        id = "whisper-tiny",
        name = "Whisper Tiny (INT8)",
        kind = ModelKind.WHISPER_ASR,
        profile = PerformanceProfile.EFFICIENCY,
        languagesSummary = "EN · DE · AR (99 languages)",
        license = "MIT",
        estimatedRamMb = 240,
        description = "Fastest & lightest model. Best battery life; good for English, basic German/Arabic.",
        files = listOf(
            ModelFileSpec(
                fileName = "tiny-encoder.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/main/tiny-encoder.int8.onnx",
                sizeBytes = 12_937_772L,
                sha256 = "d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434",
            ),
            ModelFileSpec(
                fileName = "tiny-decoder.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/main/tiny-decoder.int8.onnx",
                sizeBytes = 89_855_401L,
                sha256 = "d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925",
            ),
            ModelFileSpec(
                fileName = "tiny-tokens.txt",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/main/tiny-tokens.txt",
                sizeBytes = 816_730L,
                sha256 = null,
            ),
        ),
        encoderFile = "tiny-encoder.int8.onnx",
        decoderFile = "tiny-decoder.int8.onnx",
        tokensFile = "tiny-tokens.txt",
    )

    val whisperBase = ModelSpec(
        id = "whisper-base",
        name = "Whisper Base (INT8)",
        kind = ModelKind.WHISPER_ASR,
        profile = PerformanceProfile.BALANCED,
        languagesSummary = "EN · DE · AR (99 languages)",
        license = "MIT",
        estimatedRamMb = 360,
        description = "Balanced Whisper fallback. Fast live partials with EN/DE/AR support.",
        files = listOf(
            ModelFileSpec(
                fileName = "base-encoder.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-encoder.int8.onnx",
                sizeBytes = 29_120_534L,
                sha256 = "0b8fb1304b6109976038efff5ace81720e00386f3ff6b54ee8c75291ca0a1e11",
            ),
            ModelFileSpec(
                fileName = "base-decoder.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-decoder.int8.onnx",
                sizeBytes = 130_672_026L,
                sha256 = "9759d217388a01b3a4c7c15533201067b48ae819c4daafc8624e64b9409dc02d",
            ),
            ModelFileSpec(
                fileName = "base-tokens.txt",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-tokens.txt",
                sizeBytes = 816_730L,
                sha256 = null,
            ),
        ),
        encoderFile = "base-encoder.int8.onnx",
        decoderFile = "base-decoder.int8.onnx",
        tokensFile = "base-tokens.txt",
    )

    val whisperSmall = ModelSpec(
        id = "whisper-small",
        name = "Whisper Small (INT8)",
        kind = ModelKind.WHISPER_ASR,
        profile = PerformanceProfile.QUALITY,
        languagesSummary = "EN · DE · AR (99 languages)",
        license = "MIT",
        estimatedRamMb = 720,
        description = "High accuracy for German and Egyptian Arabic. Higher CPU & RAM usage.",
        files = listOf(
            ModelFileSpec(
                fileName = "small-encoder.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-encoder.int8.onnx",
                sizeBytes = 112_442_483L,
                sha256 = "4cbe7b22fa9026b843b60a68640c747de05bafb1a11b57edc0e66c232d9f33a9",
            ),
            ModelFileSpec(
                fileName = "small-decoder.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-decoder.int8.onnx",
                sizeBytes = 262_226_114L,
                sha256 = "acad50b5c782696e91b55914cc5ab4f756f1532f76e22aa6fc615f39fb69a8ee",
            ),
            ModelFileSpec(
                fileName = "small-tokens.txt",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main/small-tokens.txt",
                sizeBytes = 816_730L,
                sha256 = null,
            ),
        ),
        encoderFile = "small-encoder.int8.onnx",
        decoderFile = "small-decoder.int8.onnx",
        tokensFile = "small-tokens.txt",
    )

    val parakeetTdtV3 = ModelSpec(
        id = "parakeet-tdt-v3",
        name = "NVIDIA Parakeet TDT 0.6B v3 (INT8)",
        kind = ModelKind.NEMO_TRANSDUCER,
        profile = PerformanceProfile.QUALITY,
        languagesSummary = "EN · DE · 25 European languages (No Arabic)",
        license = "CC-BY-4.0",
        estimatedRamMb = 900,
        description = "SOTA accuracy & native punctuation for English and German. Dynamic length — much faster & cleaner than Whisper.",
        files = listOf(
            ModelFileSpec(
                fileName = "encoder.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/encoder.int8.onnx",
                sizeBytes = 652_280_177L,
                sha256 = "1afbe69c1ffdabee94755f42e4daf1d93549131a3da11356bda84fcef0f2c479",
            ),
            ModelFileSpec(
                fileName = "decoder.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/decoder.int8.onnx",
                sizeBytes = 11_848_909L,
                sha256 = "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5",
            ),
            ModelFileSpec(
                fileName = "joiner.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/joiner.int8.onnx",
                sizeBytes = 6_354_371L,
                sha256 = "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98",
            ),
            ModelFileSpec(
                fileName = "tokens.txt",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/tokens.txt",
                sizeBytes = 94_000L,
                sha256 = null,
            ),
        ),
        encoderFile = "encoder.int8.onnx",
        decoderFile = "decoder.int8.onnx",
        joinerFile = "joiner.int8.onnx",
        tokensFile = "tokens.txt",
    )

    val omnilingual300m = ModelSpec(
        id = "omnilingual-300m",
        name = "Meta Omnilingual 300M CTC (INT8)",
        kind = ModelKind.OMNILINGUAL_CTC,
        profile = PerformanceProfile.BALANCED,
        languagesSummary = "EN · DE · AR · Dialects (1,600+ languages)",
        license = "Apache-2.0",
        estimatedRamMb = 550,
        description = "Fast non-autoregressive CTC model with dynamic length. Great all-in-one for Arabic, German & English.",
        files = listOf(
            ModelFileSpec(
                fileName = "model.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12/resolve/main/model.int8.onnx",
                sizeBytes = 365_352_120L,
                sha256 = "e7c4e54ee4c4c47829cc6667d5d00ed8ea7bef1dcfeef0fce766f77752a2726c",
            ),
            ModelFileSpec(
                fileName = "tokens.txt",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12/resolve/main/tokens.txt",
                sizeBytes = 86_423L,
                sha256 = null,
            ),
        ),
        singleModelFile = "model.int8.onnx",
        tokensFile = "tokens.txt",
    )

    val whisperTurbo = ModelSpec(
        id = "whisper-turbo",
        name = "Whisper Large V3 Turbo (INT8)",
        kind = ModelKind.WHISPER_ASR,
        profile = PerformanceProfile.QUALITY,
        languagesSummary = "EN · DE · AR · Dialects (99 languages)",
        license = "MIT",
        estimatedRamMb = 1_500,
        description = "Heavy 30s-padded encoder (RTF ~2.8x on mobile CPU — slow for live captions). Prefer Parakeet or Omnilingual.",
        files = listOf(
            ModelFileSpec(
                fileName = "turbo-encoder.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-turbo/resolve/main/turbo-encoder.int8.onnx",
                sizeBytes = 674_716_297L,
                sha256 = "b02dcdf54f348741e93fe732b67d933c8dcb6735655f710640143081db38878b",
            ),
            ModelFileSpec(
                fileName = "turbo-decoder.int8.onnx",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-turbo/resolve/main/turbo-decoder.int8.onnx",
                sizeBytes = 361_080_764L,
                sha256 = "20accd02388482eb3a46bd615631adfdc85e1eb2c7db9ea3f02a40ffe6b81547",
            ),
            ModelFileSpec(
                fileName = "turbo-tokens.txt",
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-turbo/resolve/main/turbo-tokens.txt",
                sizeBytes = 816_730L,
                sha256 = null,
            ),
        ),
        encoderFile = "turbo-encoder.int8.onnx",
        decoderFile = "turbo-decoder.int8.onnx",
        tokensFile = "turbo-tokens.txt",
    )

    val asrModels: List<ModelSpec> = listOf(parakeetTdtV3, omnilingual300m, whisperBase, whisperSmall, whisperTiny, whisperTurbo)
    val allModels: List<ModelSpec> = listOf(sileroVad) + asrModels

    fun byId(id: String): ModelSpec? = allModels.firstOrNull { it.id == id }
}
