package com.music.bitchord.premium

import android.content.Intent
import java.net.URI

/**
 * `rechord://paypal?token=<order>&result=ok|cancel`, sent by the server's
 * paypalReturn page after the buyer leaves PayPal. It only says which order
 * to look at: the unlock is decided by the server when the app asks.
 */
object PaypalReturnLink {

    private const val EXTRA_CONSUMED = "rechord.paypalReturnConsumed"
    private val ORDER_ID = Regex("^[A-Z0-9]{5,40}$")

    data class Parsed(val orderId: String, val approved: Boolean)

    fun consume(intent: Intent?): Boolean {
        if (intent == null || intent.action != Intent.ACTION_VIEW || intent.getBooleanExtra(EXTRA_CONSUMED, false)) return false
        val parsed = parse(intent.dataString) ?: return false
        intent.putExtra(EXTRA_CONSUMED, true)
        PremiumAccess.onPaypalReturn(parsed.orderId, parsed.approved)
        return true
    }

    fun parse(value: String?): Parsed? {
        val uri = runCatching { URI(value ?: return null) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() != "rechord" || uri.host?.lowercase() != "paypal") return null
        val params = uri.rawQuery.orEmpty().split('&').mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
        }.toMap()
        val orderId = params["token"]?.takeIf { ORDER_ID.matches(it) } ?: return null
        return Parsed(orderId, params["result"] == "ok")
    }
}
