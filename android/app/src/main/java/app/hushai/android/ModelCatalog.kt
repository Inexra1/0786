package app.hushai.android

/**
 * Catalog of GGUF models Novamp knows about. This is metadata only: no weights live in Git
 * (see the root .gitignore), and `experimental` entries are not downloadable from inside the
 * app yet — they describe models we may sideload manually so the residency policy can reason
 * about them before any download UI exists.
 *
 * Ids `swift` / `smart` / `genius` are the long-standing in-app tier ids stored in
 * preferences and conversation history, so they must never be renamed.
 */
object ModelCatalog {

    /** Residency class. At most one [HEAVY] model may be resident; see ModelResidencyPolicy. */
    enum class Tier { LIGHT, HEAVY }

    /**
     * @param estimatedMb Estimated resident RAM (weights as paged in + KV/context overhead),
     *   not the on-disk file size. Deliberately conservative: the residency budget compares
     *   this number against free device RAM, and under-estimating is how a 4 GB phone OOMs.
     * @param sizeMb On-disk GGUF size, shown in the UI as the download size.
     * @param projectorFileName Optional `mmproj` vision projector that must be loaded
     *   alongside a multimodal model. `projectorDownloadUrl` is its download location.
     * @param experimental True when the model is catalogued for planning/sideloading only.
     *   Experimental models are excluded from [downloadable] and from the in-app picker flow.
     */
    data class Entry(
        val id: String,
        val label: String,
        val tier: Tier,
        val estimatedMb: Int,
        val filename: String,
        val downloadUrl: String,
        val sizeMb: Int = estimatedMb,
        val minRamGb: Int = 3,
        val experimental: Boolean = false,
        val projectorFileName: String? = null,
        val projectorDownloadUrl: String? = null
    ) {
        /** True when this (multimodal) entry needs its mmproj projector file as well. */
        val needsProjector: Boolean get() = projectorFileName != null
    }

    val all: List<Entry> = listOf(
        // --- Downloadable in-app (the verified two-phone baseline) ---
        Entry(
            id = "swift",
            label = "Swift · Qwen3 0.6B Q4_K_M",
            tier = Tier.LIGHT,
            // 484 MB file; ~700 MB resident once a 2048-token context is allocated.
            estimatedMb = 700,
            filename = "qwen3-0.6b-q4.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen_Qwen3-0.6B-GGUF/resolve/main/Qwen_Qwen3-0.6B-Q4_K_M.gguf",
            sizeMb = 484,
            minRamGb = 3
        ),
        Entry(
            id = "smart",
            label = "Smart · Qwen3 1.7B Q4_K_M",
            tier = Tier.HEAVY,
            // 1280 MB file; ~1600 MB resident. The only HEAVY model that fits the
            // Redmi's residency budget alone, so it evicts everything else.
            estimatedMb = 1600,
            filename = "qwen3-1.7b-q4.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen_Qwen3-1.7B-GGUF/resolve/main/Qwen_Qwen3-1.7B-Q4_K_M.gguf",
            sizeMb = 1280,
            minRamGb = 4
        ),
        Entry(
            id = "genius",
            label = "Genius · Qwen3 4B Q4_K_M",
            tier = Tier.HEAVY,
            estimatedMb = 2900,
            filename = "qwen3-4b-q4.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            sizeMb = 2500,
            minRamGb = 6
        ),

        // --- Experimental / sideload-only (not offered for in-app download yet) ---
        // Compact vision model. Its mmproj projector must be stored next to the GGUF;
        // the native bridge cannot run vision models yet, so this entry exists so the
        // catalog/residency policy can account for the footprint before that lands.
        Entry(
            id = "smolvlm-500m",
            label = "SmolVLM 500M Instruct Q4_K_M (vision, experimental)",
            tier = Tier.LIGHT,
            estimatedMb = 650,
            filename = "smolvlm-500m-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/bartowski/SmolVLM-500M-Instruct-GGUF/resolve/main/SmolVLM-500M-Instruct-Q4_K_M.gguf",
            sizeMb = 470,
            minRamGb = 3,
            experimental = true,
            projectorFileName = "mmproj-smolvlm-500m-f16.gguf",
            projectorDownloadUrl = "https://huggingface.co/bartowski/SmolVLM-500M-Instruct-GGUF/resolve/main/mmproj-F16.gguf"
        ),
        Entry(
            id = "qwen2.5-vl-3b",
            label = "Qwen2.5-VL 3B Instruct Q4_K_M (vision, experimental)",
            tier = Tier.HEAVY,
            estimatedMb = 2600,
            filename = "qwen2.5-vl-3b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
            sizeMb = 2100,
            minRamGb = 6,
            experimental = true,
            projectorFileName = "mmproj-qwen2.5-vl-3b-q8_0.gguf",
            projectorDownloadUrl = "https://huggingface.co/Qwen/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf"
        ),
        // A second small text model: cheap enough to stay resident next to Swift
        // (700 + 950 MB fits the Redmi budget) for quick side-by-side chat.
        Entry(
            id = "llama-3.2-1b",
            label = "Llama 3.2 1B Instruct Q4_K_M (experimental)",
            tier = Tier.LIGHT,
            estimatedMb = 950,
            filename = "llama-3.2-1b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sizeMb = 730,
            minRamGb = 4,
            experimental = true
        )
    )

    /** Entries the in-app downloader may fetch. Experimental entries are never included. */
    val downloadable: List<Entry> = all.filter { !it.experimental }

    fun byId(id: String?): Entry? = all.firstOrNull { it.id == id }

    fun byFilename(filename: String?): Entry? =
        all.firstOrNull { it.filename.equals(filename?.substringAfterLast('/'), ignoreCase = true) }

    /**
     * Resolves a catalog entry for a model file path. Falls back to null for sideloaded
     * files; callers then treat the file as a LIGHT model sized by its on-disk length.
     */
    fun byPath(path: String?): Entry? = byFilename(path?.substringAfterLast('/'))
}
