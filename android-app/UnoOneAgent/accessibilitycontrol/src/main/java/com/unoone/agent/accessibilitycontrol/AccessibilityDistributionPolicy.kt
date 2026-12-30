package com.unoone.agent.accessibilitycontrol

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/** Host APK authority, not library debug status, device developer options or an app preference. */
object AccessibilityDistributionPolicy {
    const val DENIED = "Accessibility is unavailable in this build."
    internal fun allowsFlags(flags: Int?): Boolean = flags != null &&
        flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    // Eligibility only. This neither queries nor grants user authorization.
    @Suppress("DEPRECATION") // API 28-compatible PackageManager / Bundle overloads.
    fun allows(context: Context): Boolean = runCatching {
        val host = context.applicationInfo
        if (allowsFlags(host.flags)) return@runCatching true
        if ((host.packageName != "com.unoone.agent" && host.packageName != "com.unoone.agent.beta") ||
            context.packageName != host.packageName) {
            return@runCatching false
        }
        val component = ComponentName(context, UnoOneAccessibilityService::class.java)
        val service = context.packageManager.getServiceInfo(component, PackageManager.GET_META_DATA)
        service.packageName == host.packageName && service.name == component.className &&
            !service.exported && service.permission == Manifest.permission.BIND_ACCESSIBILITY_SERVICE &&
            service.metaData?.get("com.unoone.agent.ACCESSIBILITY_RELEASE") == true
    }.getOrDefault(false)

    fun requireAllowed(context: Context) { check(allows(context)) { DENIED } }
}
