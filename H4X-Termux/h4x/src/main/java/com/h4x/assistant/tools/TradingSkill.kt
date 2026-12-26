package com.h4x.assistant.tools

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Upgraded Risk & Position Sizing Check v2 for a planned stock BUY.
 * Never predicts prices and never places orders.
 *
 * v0.157.0 2x upgrades:
 * - Risk-to-Reward ratio (RR), capital deployment %, position value, estimated charges buffer.
 * - Tiered verdict (A_PLUS_SETUP, RISK_CHECK_PASSED, DO_NOT_TRADE).
 * - Suggested partial profit booking levels (T1 at 1:1.5, T2 at target) & breakeven estimate.
 */
object TradingSkill {

    private const val MAX_RISK_FRACTION = 0.01
    private const val EST_ROUND_TRIP_FEE_RATE = 0.002 // ~0.20% conservative fee/tax safety buffer

    fun check(capital: Double, entry: Double, stop: Double, target: Double, needMoney: Boolean): JsonObject {
        val reasons = JsonArray()
        if (needMoney) reasons.add("Money is borrowed or needed for essentials.")
        val valid = capital > 0 && entry > 0 && stop > 0 && stop < entry && target > entry
        var qty = 0.0
        var rr = 0.0
        var riskPerShare = 0.0
        var positionValue = 0.0
        var estFees = 0.0
        var plannedLoss = 0.0
        var plannedGain = 0.0
        var capitalDeployedPct = 0.0
        var breakeven = 0.0
        var t1Partial = 0.0

        if (!valid) {
            reasons.add("Need capital, entry, a stop-loss below entry and a target above entry.")
        } else {
            riskPerShare = entry - stop
            rr = (target - entry) / riskPerShare
            qty = floor(min((capital * MAX_RISK_FRACTION) / riskPerShare, capital / entry))
            if (rr < 2.0) reasons.add("Target is less than 2 times the risk (R:R ${round2(rr)}).")
            if (qty < 1) reasons.add("Even 1 share breaks the 1% risk limit or exceeds capital.")
            if (qty >= 1) {
                positionValue = qty * entry
                estFees = positionValue * EST_ROUND_TRIP_FEE_RATE
                plannedLoss = qty * riskPerShare + estFees
                plannedGain = qty * (target - entry) - estFees
                capitalDeployedPct = (positionValue / capital) * 100.0
                breakeven = entry + (estFees / qty)
                t1Partial = entry + riskPerShare * 1.5
            }
        }

        val passed = reasons.size() == 0
        val rating = when {
            !passed -> "DO_NOT_TRADE"
            rr >= 3.0 && capitalDeployedPct <= 50.0 -> "A_PLUS_SETUP"
            else -> "RISK_CHECK_PASSED"
        }

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("verdict", if (passed) "RISK_CHECK_PASSED" else "DO_NOT_TRADE")
            addProperty("risk_rating", rating)
            add("reasons", reasons)
            if (valid) {
                addProperty("risk_reward_ratio", round2(rr))
                addProperty("risk_per_share", round2(riskPerShare))
                addProperty("max_risk_allowed_rs", round2(capital * MAX_RISK_FRACTION))
                addProperty("suggested_t1_partial_1_5r", round2(t1Partial))
                addProperty("breakeven_est_after_fees", round2(breakeven))
            }
            if (passed) {
                addProperty("max_quantity", qty.toLong())
                addProperty("position_value_rs", round2(positionValue))
                addProperty("capital_deployed_pct", round2(capitalDeployedPct))
                addProperty("est_charges_buffer_rs", round2(estFees))
                addProperty("planned_loss_at_stop_incl_fees", round2(plannedLoss))
                addProperty("planned_net_gain_at_target", round2(plannedGain))
            }
            addProperty(
                "note",
                "Passing does NOT guarantee profit. Price can gap past stop-loss. Actual brokerage/STT/GST vary."
            )
        }
    }

    private fun round2(v: Double): Double = (v * 100.0).roundToLong() / 100.0
}
