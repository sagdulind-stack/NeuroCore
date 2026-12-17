package org.neurocore.live.routing

/**
 * Selects only confirmed-free models that support real-time audio.
 *
 * Provider adapters are responsible for discovering models and translating live provider
 * responses (quota, rate limit, invalid key) into this neutral model. This class never
 * attempts a paid fallback and never guesses that an unknown billing tier is free.
 */
class FreeModelRouter {

    fun chooseRealtimeModel(
        models: List<FreeModel>,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): ModelRoutingDecision {
        val candidates = models.filter { model ->
            model.billing == ModelBilling.FREE &&
                model.hasCredential &&
                ModelCapability.REALTIME_AUDIO in model.capabilities &&
                model.availability != ModelAvailability.DISABLED &&
                model.availability != ModelAvailability.INVALID_CREDENTIALS
        }

        val available = candidates
            .filter { model ->
                model.availability == ModelAvailability.AVAILABLE ||
                    (model.availability == ModelAvailability.RATE_LIMITED &&
                        (model.retryAfterEpochMillis ?: Long.MAX_VALUE) <= nowEpochMillis)
            }
            .sortedWith(compareBy<FreeModel> { it.priority }.thenBy { it.providerId }.thenBy { it.modelId })

        if (available.isNotEmpty()) {
            return ModelRoutingDecision.UseModel(available.first())
        }

        val allRateLimited = candidates.isNotEmpty() &&
            candidates.all { model ->
                model.availability == ModelAvailability.RATE_LIMITED &&
                    (model.retryAfterEpochMillis ?: Long.MAX_VALUE) > nowEpochMillis
            }

        if (allRateLimited) {
            return ModelRoutingDecision.AllFreeRealtimeModelsExhausted(
                checkedModelCount = candidates.size
            )
        }

        // If every candidate is temporarily unavailable, do not misreport a quota exhaustion.
        // The call coordinator can show a temporary connection error and offer a retry.
        val hasTemporaryCandidate = candidates.any {
            it.availability == ModelAvailability.TEMPORARILY_UNAVAILABLE ||
                (it.availability == ModelAvailability.RATE_LIMITED &&
                    (it.retryAfterEpochMillis ?: Long.MAX_VALUE) > nowEpochMillis)
        }

        return if (hasTemporaryCandidate) {
            ModelRoutingDecision.NoEligibleRealtimeModel(candidates.size)
        } else {
            ModelRoutingDecision.NoEligibleRealtimeModel(candidates.size)
        }
    }
}
