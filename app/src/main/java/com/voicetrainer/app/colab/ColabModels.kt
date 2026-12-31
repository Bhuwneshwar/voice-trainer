package com.voicetrainer.app.colab

enum class ColabSubscriptionTier(val displayName: String) {
    SUBSCRIPTION_TIER_UNSPECIFIED("Unspecified"),
    SUBSCRIPTION_TIER_FREE("Colab Free"),
    SUBSCRIPTION_TIER_PRO("Colab Pro"),
    SUBSCRIPTION_TIER_PRO_PLUS("Colab Pro+");

    companion object {
        fun fromWire(raw: String?): ColabSubscriptionTier {
            return entries.firstOrNull { it.name == raw } ?: SUBSCRIPTION_TIER_UNSPECIFIED
        }
    }
}

data class ColabSubscription(
    val tier: ColabSubscriptionTier
)

data class ColabRuntimeSpecKey(
    val variant: String,
    val accelerator: String,
    val shape: String
) {
    fun storageKey(): String = "$variant|$accelerator|$shape"

    fun displayLabel(): String {
        val kind = when (variant) {
            "VARIANT_GPU" -> "GPU ($accelerator)"
            "VARIANT_TPU" -> "TPU ($accelerator)"
            else -> "CPU"
        }
        val mem = if (shape == "SHAPE_HIGHMEM") "High-RAM" else "Standard"
        return "$kind • $mem"
    }

    val isGpu: Boolean get() = variant == "VARIANT_GPU"

    companion object {
        fun fromStorageKey(raw: String): ColabRuntimeSpecKey? {
            val parts = raw.split('|')
            if (parts.size != 3) return null
            return ColabRuntimeSpecKey(parts[0], parts[1], parts[2])
        }

        val DEFAULT_CPU = ColabRuntimeSpecKey("VARIANT_CPU", "NONE", "SHAPE_STANDARD")
        val DEFAULT_T4 = ColabRuntimeSpecKey("VARIANT_GPU", "T4", "SHAPE_STANDARD")
    }
}

data class ColabRuntimeSpec(
    val key: ColabRuntimeSpecKey,
    val eligible: Boolean
)

data class ColabConnectionInfo(
    val url: String,
    val token: String,
    val expireTime: String
)

data class ColabRuntime(
    val name: String,
    val version: String?,
    val runtimeSpec: ColabRuntimeSpecKey,
    val connectionInfo: ColabConnectionInfo?
) {
    val runtimeId: String
        get() = name.removePrefix("runtimes/")
}

data class ColabOperation(
    val name: String,
    val done: Boolean,
    val errorCode: Int?,
    val errorMessage: String?,
    val runtime: ColabRuntime?
)

class ColabApiException(
    val httpStatus: Int,
    val rpcCode: Int? = null,
    override val message: String
) : IllegalStateException(message)
