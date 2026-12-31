package com.unoone.agent

/** An unexempted phone may only repeat a successful E2B start in a visible session.
 * The receipt is bound to the local hardware and model by ModelManager. The native
 * owner consumes it before loading. A crash cannot reuse that same receipt on a loop.
 */
internal object ModelStartPolicy {
    enum class Mode { EXEMPT, FOREGROUND, DEFER }

    fun decide(
        exempt: Boolean, resumed: Boolean, unlocked: Boolean, interactive: Boolean,
        e2b: Boolean, passedAt: Long?, consumedAt: Long
    ): Mode = when {
        e2b && consumedAt > 0 && (passedAt == null || passedAt <= consumedAt) -> Mode.DEFER
        exempt -> Mode.EXEMPT
        !resumed || !interactive || !unlocked || !e2b -> Mode.DEFER
        passedAt == null || passedAt <= 0 -> Mode.DEFER
        else -> Mode.FOREGROUND
    }
}
