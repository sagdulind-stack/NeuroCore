package org.neurocore.live.routing

/**
 * Metadata for a provider model discovered through that provider's public model/catalog API.
 * A model is considered eligible only when the provider confirms that its current access tier
 * is free; trial credits and paid fallback routes must never be treated as free.
 */
enum class ModelBilling {
    FREE,
    PAID,
    TRIAL_OR_CREDIT
}

enum class ModelCapability {
    TEXT,
    REALTIME_AUDIO
}

enum class ModelAvailability {
    AVAILABLE,
    RATE_LIMITED,
    TEMPORARILY_UNAVAILABLE,
    INVALID_CREDENTIALS,
    DISABLED
}

data class FreeModel(
    val providerId: String,
    val modelId: String,
    val displayName: String,
    val billing: ModelBilling,
    val capabilities: Set<ModelCapability>,
    val hasCredential: Boolean,
    val availability: ModelAvailability = ModelAvailability.AVAILABLE,
    val priority: Int = 100,
    val retryAfterEpochMillis: Long? = null
)

sealed interface ModelRoutingDecision {
    data class UseModel(val model: FreeModel) : ModelRoutingDecision

    data class AllFreeRealtimeModelsExhausted(
        val checkedModelCount: Int
    ) : ModelRoutingDecision

    data class NoEligibleRealtimeModel(
        val checkedModelCount: Int
    ) : ModelRoutingDecision
}
