package io.github.lnrdo.mytidal.core

/** TIDAL's names for what a song can be heard in at best: Max (hi-res lossless), HiFi (CD-quality lossless), or only a lossy stream. */
enum class MaxTier { MAX, HIFI, LOSSY, UNKNOWN }

/**
 * The best quality that TIDAL has for a song, read from its tags and not from what plays now: a song heard in AAC on a mobile network can be Max in the catalogue.
 */
object MaxQuality {
    /** The best tier that [tags] (such as HIRES_LOSSLESS, LOSSLESS or DOLBY_ATMOS) announce. No tags at all says nothing, so the tier is unknown. */
    fun of(tags: List<String>): MaxTier = when {
        tags.isEmpty() -> MaxTier.UNKNOWN
        tags.any { it == "HIRES_LOSSLESS" || it == "MQA" } -> MaxTier.MAX
        "LOSSLESS" in tags -> MaxTier.HIFI
        else -> MaxTier.LOSSY
    }

    /** The better of two tiers; an unknown one gives way to the other. */
    fun best(a: MaxTier, b: MaxTier): MaxTier = if (rank(a) >= rank(b)) a else b

    private fun rank(tier: MaxTier) = when (tier) { MaxTier.MAX -> 3; MaxTier.HIFI -> 2; MaxTier.LOSSY -> 1; MaxTier.UNKNOWN -> 0 }
}
