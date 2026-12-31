package com.voicetrainer.app.colab

/**
 * Maps JSON payloads from `colaboratory.googleapis.com` REST API v1/v1beta into typed models.
 */
object ColabJsonCodec {

    fun parseSubscription(jsonText: String): ColabSubscription {
        val root = MiniJson.parseObject(jsonText)
        return ColabSubscription(
            tier = ColabSubscriptionTier.fromWire(root.str("tier"))
        )
    }

    fun parseRuntimeSpecs(jsonText: String): List<ColabRuntimeSpec> {
        val root = MiniJson.parseObject(jsonText)
        val specsArr = root.arr("runtimeSpecs").orEmpty()
        return specsArr.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val obj = item as? Map<String, Any?> ?: return@mapNotNull null
            val keyObj = obj.obj("key") ?: return@mapNotNull null
            ColabRuntimeSpec(
                key = parseSpecKey(keyObj),
                eligible = obj.bool("eligible") ?: false
            )
        }
    }

    fun parseRuntimes(jsonText: String): List<ColabRuntime> {
        val root = MiniJson.parseObject(jsonText)
        val arr = root.arr("runtimes").orEmpty()
        return arr.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val obj = item as? Map<String, Any?> ?: return@mapNotNull null
            parseRuntimeMap(obj)
        }
    }

    fun parseRuntime(jsonText: String): ColabRuntime {
        val root = MiniJson.parseObject(jsonText)
        return parseRuntimeMap(root)
    }

    fun parseOperation(jsonText: String): ColabOperation {
        val root = MiniJson.parseObject(jsonText)
        val errObj = root.obj("error")
        val respObj = root.obj("response")
        val runtime = respObj?.let { parseRuntimeMap(it) }
        return ColabOperation(
            name = root.str("name").orEmpty(),
            done = root.bool("done") ?: false,
            errorCode = errObj?.numInt("code"),
            errorMessage = errObj?.str("message"),
            runtime = runtime
        )
    }

    fun buildCreateRuntimeBody(spec: ColabRuntimeSpecKey, version: String? = null): String {
        val payload = LinkedHashMap<String, Any?>()
        payload["runtimeSpec"] = mapOf(
            "variant" to spec.variant,
            "accelerator" to spec.accelerator,
            "shape" to spec.shape
        )
        if (!version.isNullOrBlank()) {
            payload["version"] = version
        }
        return MiniJson.stringify(payload)
    }

    fun extractGoogleErrorMessage(jsonText: String): String {
        return runCatching {
            val root = MiniJson.parseObject(jsonText)
            root.obj("error")?.str("message")
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: jsonText.take(200).ifBlank { "HTTP error" }
    }

    private fun parseSpecKey(obj: Map<String, Any?>): ColabRuntimeSpecKey {
        return ColabRuntimeSpecKey(
            variant = obj.str("variant") ?: "VARIANT_CPU",
            accelerator = obj.str("accelerator") ?: "NONE",
            shape = obj.str("shape") ?: "SHAPE_STANDARD"
        )
    }

    private fun parseRuntimeMap(obj: Map<String, Any?>): ColabRuntime {
        val specMap = obj.obj("runtimeSpec") ?: emptyMap()
        val connMap = obj.obj("connectionInfo")
        val connInfo = if (connMap != null && !connMap.str("url").isNullOrBlank()) {
            ColabConnectionInfo(
                url = connMap.str("url").orEmpty(),
                token = connMap.str("token").orEmpty(),
                expireTime = connMap.str("expireTime").orEmpty()
            )
        } else {
            null
        }
        return ColabRuntime(
            name = obj.str("name").orEmpty(),
            version = obj.str("version"),
            runtimeSpec = parseSpecKey(specMap),
            connectionInfo = connInfo
        )
    }
}
