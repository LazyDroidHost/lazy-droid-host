package io.github.lazydroidhost.app.tunnel

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.util.Base64

object TunnelToken {
    private val shape = Regex("eyJ[A-Za-z0-9+/_-]+=*")

    /**
     * Finds the tunnel token in what was pasted: the token alone, or one of the install commands that
     * Cloudflare shows around it. Null if there is none, or if it was cut off.
     */
    fun find(text: String): String? = shape.findAll(text).map { it.value }.firstOrNull(::isToken)

    /** A token is JSON in base64, with the account ("a"), the tunnel ("t") and its secret ("s"). */
    private fun isToken(text: String): Boolean = try {
        val json = Base64.getDecoder().decode(text.replace('-', '+').replace('_', '/')).decodeToString()
        val fields = Json.parseToJsonElement(json).jsonObject
        listOf("a", "t", "s").all { (fields[it] as? JsonPrimitive)?.content?.isNotBlank() == true }
    } catch (_: IllegalArgumentException) { // also covers SerializationException
        false
    }
}
