package com.unoone.agent.ui.viewmodel

/** Turn admission codes into next steps. Never override a rejected model check. */
internal data class SetupGuidance(val message: String, val incompatible: Boolean = false)

internal fun setupGuidance(reason: String): SetupGuidance = when (reason.substringBefore(' ')) {
    "RUNTIME_MISMATCH" -> SetupGuidance(
        "This model needs a compatible 64-bit ARM phone, Android version and native libraries. " +
            "Check Model status for device details. Retrying the same download will not fix compatibility.", true)
    "PERMANENT_MEMORY_MISFIT" -> SetupGuidance(
        "The memory estimate exceeds this device’s budget. Gemma 4 E2B needs at least 8 GB of RAM. " +
            "Check Model status before downloading.", true)
    "MEMORY_PRESSURE" -> SetupGuidance("Close other apps to free memory, then try again.")
    "INSUFFICIENT_STORAGE", "STORAGE_POLICY_CAP" -> SetupGuidance(
        "Check available storage and download limits in Model status. Leave space for the model and temporary files.")
    "NETWORK_POLICY" -> SetupGuidance("Connect to unmetered Wi-Fi, then try again. The model download needs a connection.")
    "DISABLED" -> SetupGuidance("Enable UnoOne before starting model setup.")
    else -> SetupGuidance("Open Model status to review the device check, then try again.")
}

/** Manual downloads may stage files without loading. SmartDeploy promises to try to run the model. */
internal fun automaticSetupBlock(
    allowed: Boolean, reason: String, totalRam: Long? = null, minimumRam: Long = 0
): SetupGuidance? {
    if (!allowed) return setupGuidance(reason)
    // Only a measured device below the manifest floor can stop automatic staging here.
    // Free RAM and heap estimates fluctuate. Activation will check those again.
    if (totalRam != null && totalRam < minimumRam) return setupGuidance("PERMANENT_MEMORY_MISFIT")
    return null
}
