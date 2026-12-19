package cn.duxinglan.rtc.client.signaling

import org.json.JSONObject
import org.webrtc.SessionDescription
import org.webrtc.SessionDescription.Type

internal sealed interface Signal {
    data class Initialized(val id: String) : Signal
    data class Description(val id: String, val sdp: SessionDescription) : Signal
}

/** 各层分别校验，避免把未知端点消息误当应答。 */
internal object SignalCodec {
    private const val INIT = 0
    private const val ENDPOINT = 1
    private const val OFFER = 0
    private const val ANSWER = 1

    fun init() = """{"type":0,"data":{"protocol":"webrtc"}}"""

    fun decode(text: String, endpoint: String?): Signal? {
        val message = JSONObject(text)
        val data = message.getJSONObject("data")
        val id = data.get("id") as String
        return when (message.get("type")) {
            INIT -> {
                check(endpoint == null && id.isNotBlank())
                Signal.Initialized(id)
            }
            ENDPOINT -> if (id == endpoint) Signal.Description(id, parse(data.getJSONObject("data"))) else null
            else -> null
        }
    }

    private fun parse(data: JSONObject): SessionDescription {
        val inner = data.getJSONObject("data")
        val type = when (data.get("type")) {
            OFFER -> Type.OFFER
            ANSWER -> Type.ANSWER
            else -> error("未知描述类型")
        }
        require(inner.get("type") == type.canonicalForm())
        return SessionDescription(type, (inner.get("sdp") as String).also { require(it.isNotBlank()) })
    }

    fun encode(id: String, description: SessionDescription): String {
        val code = when (description.type) {
            Type.OFFER -> OFFER
            Type.ANSWER -> ANSWER
            else -> error("不支持发送此描述")
        }
        val body = JSONObject().put("type", description.type.canonicalForm()).put("sdp", description.description)
        val message = JSONObject().put("type", code).put("data", body)
        val endpoint = JSONObject().put("id", id).put("data", message)
        return JSONObject().put("type", ENDPOINT).put("data", endpoint).toString()
    }
}
