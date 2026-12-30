package com.unoone.agent.distribution

import android.content.Context
import com.unoone.agent.accessibilitycontrol.AccessibilityDistributionPolicy
import com.unoone.agent.core.task.TaskCapability
import com.unoone.agent.core.task.TaskScope

/** Distribution is independent of consent, safety posture and master enable. No runtime unlock. */
object DistributionPolicy {
    const val RESTRICTED_REASON = "Restricted release: cross-app Accessibility automation and Owl planning are unavailable. This build is not Google Play approved."
    const val DEVELOPMENT_LABEL = "Optional Accessibility controls · Android permission required · no Google Play approval"
    const val APP_FUNCTIONS_STATUS = "AppFunctions: experimental, permission-gated, not integrated; no cross-app access claimed"
    val label: String get() = if (DistributionBuild.DEVELOPMENT) DEVELOPMENT_LABEL else RESTRICTED_REASON
    fun allowsDeviceAutomation(): Boolean = DistributionBuild.DEVELOPMENT
    fun allowsDeviceAutomation(context: Context): Boolean = DistributionBuild.DEVELOPMENT &&
        AccessibilityDistributionPolicy.allows(context)
    fun admits(scope: TaskScope): Boolean = allowsDeviceAutomation() ||
        (TaskCapability.UI_READ !in scope.capabilities && TaskCapability.UI_WRITE !in scope.capabilities)
    fun requireDeviceAutomation() { check(allowsDeviceAutomation()) { RESTRICTED_REASON } }
    fun requireDeviceAutomation(context: Context) { check(allowsDeviceAutomation(context)) { RESTRICTED_REASON } }
}
