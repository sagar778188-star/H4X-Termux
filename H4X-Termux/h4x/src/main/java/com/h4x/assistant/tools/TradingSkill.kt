package com.h4x.assistant.tools

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlin.math.floor
import kotlin.math.min

/**
 * Risk check for a planned stock BUY. It never predicts prices and never places orders.
 * Limits: at most 1% of capital at risk, and target at least 2x the stop-loss distance.
 */
object TradingSkill {

    fun check(capital: Double, entry: Double, stop: Double, target: Double, needMoney: Boolean): JsonObject {
        val reasons = JsonArray()
        if (needMoney) reasons.add("Money is borrowed or needed for essentials.")
        val valid = capital > 0 && entry > 0 && stop > 0 && stop < entry && target > entry
        var qty = 0.0
        if (!valid) {
            reasons.add("Need capital, entry, a stop-loss below entry and a target above entry.")
        } else {
            val risk = entry - stop
            qty = floor(min(capital * 0.01 / risk, capital / entry))
            if ((target - entry) / risk < 2.0) reasons.add("Target is less than 2 times the risk.")
            if (qty < 1) reasons.add("Even 1 share breaks the 1 percent risk limit or the capital.")
        }
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("verdict", if (reasons.size() == 0) "RISK_CHECK_PASSED" else "DO_NOT_TRADE")
            add("reasons", reasons)
            if (reasons.size() == 0) {
                addProperty("max_quantity", qty.toLong())
                addProperty("planned_loss_at_stop", qty * (entry - stop))
            }
            addProperty("note", "Passing does not mean profit. Price can gap past the stop-loss. Charges and tax are extra.")
        }
    }
}
