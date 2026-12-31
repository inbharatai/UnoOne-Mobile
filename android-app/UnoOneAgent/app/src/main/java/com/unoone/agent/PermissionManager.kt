package com.unoone.agent

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.unoone.agent.accessibilitycontrol.UnoOneAccessibilityService
import com.unoone.agent.core.safety.PermissionRequirement
import com.unoone.agent.phonecontrol.ScreenshotCapture
import com.unoone.agent.screenshot.ScreenshotPermissionActivity

object PermissionManager {

    /**
     * Only permissions needed for the explicitly enabled background voice service are requested
     * during setup. Camera and Calendar are requested by the tool safety pipeline at first use;
     * Contacts are not declared. Calendar WRITE is never in this setup request: only an explicit
     * native conversation calendar-write gesture can request it; a grant is not action approval.
     */
    val REQUIRED_PERMISSIONS = mutableListOf(
        Manifest.permission.RECORD_AUDIO
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    fun getPermanentlyDeniedPermissions(activity: android.app.Activity): List<String> {
        return REQUIRED_PERMISSIONS.filter { perm ->
            ContextCompat.checkSelfPermission(activity, perm) != PackageManager.PERMISSION_GRANTED &&
            !activity.shouldShowRequestPermissionRationale(perm)
        }
    }

    fun getAccessibilitySettingsIntent(): Intent {
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }

    fun getAppSettingsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun getBatteryOptimizationIntent(context: Context): Intent {
        if (!isIgnoringBatteryOptimizations(context)) {
            val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                "package:${context.packageName}".toUri())
            if (request.resolveActivity(context.packageManager) != null) return request
        }
        return Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    }

    /**
     * Returns an intent for the device manufacturer's autostart/battery settings,
     * or null if the device doesn't have a known manufacturer-specific settings screen.
     * Works across Xiaomi (MIUI), Samsung, Huawei, Oppo, Vivo, and Asus.
     */
    fun getAutostartIntent(context: Context): Intent? {
        val family = com.unoone.agent.core.platform.OemProfile.of(Build.MANUFACTURER)
        return com.unoone.agent.core.platform.OemProfile.autostartComponents(family)
            .firstNotNullOfOrNull { (pkg, cls) -> tryIntent(context, ComponentName(pkg, cls)) }
    }

    /** The one line to show for this phone's background policy (unit-tested mapping). */
    fun vendorGuidance(): String =
        com.unoone.agent.core.platform.OemProfile.guidance(
            com.unoone.agent.core.platform.OemProfile.of(Build.MANUFACTURER))

    /**
     * Try to create an intent for a specific component. Returns null if the
     * component doesn't exist on this device (non-MIUI phones, etc.) — probed via
     * PackageManager so vendor fallbacks are genuinely reachable.
     */
    private fun tryIntent(context: Context, component: ComponentName): Intent? {
        val intent = Intent().setComponent(component)
        // Probe before returning: a component name that the device's package manager doesn't
        // resolve would otherwise surface as a runtime ActivityNotFoundException — which made
        // the OPPO fallback and the onboarding handler dead paths.
        return if (context.packageManager.resolveActivity(intent, 0) != null) intent else null
    }

    /**
     * Whether a given [PermissionRequirement] is currently satisfied on this device. Single source
     * of truth for the access check (SafetyPipeline delegates here).
     */
    fun isRequirementSatisfied(context: Context, requirement: PermissionRequirement): Boolean = when (requirement) {
        is PermissionRequirement.RuntimePerm ->
            ContextCompat.checkSelfPermission(context, requirement.permission) == PackageManager.PERMISSION_GRANTED
        PermissionRequirement.Overlay -> Settings.canDrawOverlays(context)
        PermissionRequirement.Accessibility -> UnoOneAccessibilityService.isEnabled()
        PermissionRequirement.MediaProjection -> ScreenshotCapture.hasPermission()
        PermissionRequirement.None -> true
    }

    /**
     * The settings/activity intent that lets the user grant a [PermissionRequirement], or null for
     * runtime perms (those are requested via `requestPermissions`, not an intent) and for None.
     */
    fun getRequirementIntent(context: Context, requirement: PermissionRequirement): Intent? = when (requirement) {
        is PermissionRequirement.RuntimePerm -> null
        PermissionRequirement.Overlay ->
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())
        PermissionRequirement.Accessibility ->
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        PermissionRequirement.MediaProjection ->
            Intent(context, ScreenshotPermissionActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        PermissionRequirement.None -> null
    }
}
