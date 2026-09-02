package com.polbarreiro.aicallanswer.ai

/**
 * The models the app can fetch after install.
 *
 * Nothing here ships inside the APK - the download is a deliberate, user-initiated
 * step, which is also what keeps the Play Store artifact small.
 *
 * Both entries are Google's Gemma family converted to the `.task` bundle that
 * MediaPipe's LLM Inference runtime loads. Gemma is released under the Gemma
 * Terms of Use, so the host gates the file behind a licence click: the app opens
 * [licenceUrl] first, and the download only succeeds once that has been accepted
 * (an access token can be supplied for hosts that require one).
 */
data class ModelOption(
    val id: String,
    val displayName: String,
    val parameters: String,
    val approximateBytes: Long,
    val description: String,
    /** Direct link to the `.task` bundle. Editable in-app - hosts rename files. */
    val downloadUrl: String,
    /** Human-facing page carrying the licence and the current file list. */
    val licenceUrl: String,
) {
    val approximateSizeLabel: String
        get() = "%.0f MB".format(approximateBytes / 1_000_000.0)
}

object ModelCatalog {

    /** Google's smallest instruction-tuned model. The default for phone use. */
    val GEMMA_3_270M = ModelOption(
        id = "gemma3-270m-it-q8",
        displayName = "Gemma 3 270M (Instruct)",
        parameters = "270 million",
        approximateBytes = 300_000_000,
        description = "Google's smallest instruction-tuned model. Fastest to download " +
            "and runs comfortably on modest hardware. Good enough to ask who is " +
            "calling and why, which is all this app needs.",
        downloadUrl = "https://huggingface.co/litert-community/gemma-3-270m-it/resolve/main/gemma-3-270m-it-q8.task",
        licenceUrl = "https://huggingface.co/litert-community/gemma-3-270m-it",
    )

    /** A step up in quality for phones with memory to spare. */
    val GEMMA_3_1B = ModelOption(
        id = "gemma3-1b-it-int4",
        displayName = "Gemma 3 1B (Instruct)",
        parameters = "1 billion",
        approximateBytes = 555_000_000,
        description = "Noticeably better at holding a natural conversation, at roughly " +
            "double the download and a slower reply on older phones.",
        downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/Gemma3-1B-IT_multi-prefill-seq_q4_ext8_ekv1280.task",
        licenceUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT",
    )

    val all: List<ModelOption> = listOf(GEMMA_3_270M, GEMMA_3_1B)

    val default: ModelOption = GEMMA_3_270M

    fun byId(id: String?): ModelOption? = all.firstOrNull { it.id == id }
}
