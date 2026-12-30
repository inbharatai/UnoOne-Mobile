package com.unoone.agent.distribution

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Bundle
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import com.unoone.agent.accessibilitycontrol.*
import com.unoone.agent.core.device.*
import com.unoone.agent.owl.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AccessibilityReleaseBoundaryTest {
    private fun host(flags: Int): Context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        override fun getApplicationInfo() = ApplicationInfo().apply { this.flags = flags }
    }
    @Test fun unmarkedHostRequiresDebuggableBit() {
        assertFalse(AccessibilityDistributionPolicy.allows(host(0)))
        assertFalse(AccessibilityDistributionPolicy.allows(host(ApplicationInfo.FLAG_TEST_ONLY)))
        assertTrue(AccessibilityDistributionPolicy.allows(host(ApplicationInfo.FLAG_DEBUGGABLE)))
    }
    @Test fun privateBuildRequiresExactHostServiceAndBooleanMarker() = checkHost("com.unoone.agent")
    @Test fun betaRequiresExactHostServiceAndBooleanMarker() = checkHost("com.unoone.agent.beta")
    @Suppress("DEPRECATION")
    private fun checkHost(pkg: String) {
        val pm = mock<PackageManager>()
        val marker = "com.unoone.agent.ACCESSIBILITY_RELEASE"
        val host = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun getApplicationInfo() = ApplicationInfo().apply { packageName = pkg; flags = 0 }
            override fun getPackageName() = pkg
            override fun getPackageManager() = pm
        }
        val component = ComponentName(host, UnoOneAccessibilityService::class.java)
        val metadata = Bundle()
        val service = ServiceInfo().apply {
            name = component.className
            packageName = pkg
            permission = Manifest.permission.BIND_ACCESSIBILITY_SERVICE
            exported = false
            metaData = metadata
        }
        whenever(pm.getServiceInfo(component, PackageManager.GET_META_DATA))
            .thenThrow(PackageManager.NameNotFoundException()).thenReturn(service)
        fun eligible() = AccessibilityDistributionPolicy.allows(host)
        assertFalse(eligible()) // absent component in restricted APK
        assertFalse(eligible()) // absent marker
        metadata.putString(marker, "true")
        assertFalse(eligible())
        metadata.putBoolean(marker, false)
        assertFalse(eligible())
        metadata.putBoolean(marker, true)
        assertTrue(eligible())
        assertEquals(DistributionBuild.DEVELOPMENT, DistributionPolicy.allowsDeviceAutomation(host))
        service.exported = true
        assertFalse(eligible())
        service.exported = false
        service.permission = null
        assertFalse(eligible())
        service.permission = Manifest.permission.BIND_ACCESSIBILITY_SERVICE
        service.packageName = "other.app"
        assertFalse(eligible())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun restrictedHostRejectsAdapterAndLegacyServiceDispatch() = runBlocking {
        // Model the absent restricted component even under the private variant's merged manifest.
        val service = org.mockito.kotlin.spy(org.robolectric.Robolectric.buildService(UnoOneAccessibilityService::class.java).create().get())
        org.mockito.kotlin.doReturn(mock<PackageManager>()).whenever(service).getPackageManager()
        val info = service.applicationInfo
        val oldFlags = info.flags
        info.flags = 0
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            assertFalse(service.goBack())
            assertFalse(service.goHome())
            assertFalse(service.scrollDown())
            assertTrue(service.captureVisibleText().isEmpty())
            val adapter = AndroidDeviceAdapter(service)
            var observationRejected = false
            try { adapter.observe() } catch (e: IllegalStateException) {
                observationRejected = e.message == AccessibilityDistributionPolicy.DENIED
            }
            assertTrue(observationRejected)
            val epochs = DeviceEpoch()
            val snapshot = UiSnapshot("unissued", 0L, 0L, RectData(0, 0, 100, 100), emptyList())
            val guard = DeviceExecutionGuard(epochs, epochs.current(), { true }, DeviceAuthorization(observe = true))
            var dispatchRejected = false
            try { adapter.execute(DeviceAction.Home, PerceptionState(snapshot), guard) }
            catch (e: IllegalStateException) { dispatchRejected = e.message == AccessibilityDistributionPolicy.DENIED }
            assertTrue(dispatchRejected) // Distribution denied BEFORE normal snapshot/authority validation.
        } finally { info.flags = oldFlags; Dispatchers.resetMain() }
    }
    @Test fun releaseOwlRejectsBeforeObservationCaptureModelOrTaskContext() = runBlocking {
        val adapter = object : DeviceAdapter {
            override suspend fun observe(): PerceptionState = error("No observation authorized")
            override suspend fun execute(action: DeviceAction, state: PerceptionState, guard: DeviceExecutionGuard): DeviceDispatch = error("No dispatch authorized")
            override suspend fun awaitSettled(afterEventSequence: Long, timeoutMs: Long) = error("No settling authorized")
        }
        val capture = object : OwlCapturePort {
            override fun hasPermission(): Boolean = error("No capture permission query authorized")
            override suspend fun capture(): OwlCapturedImage? = error("No capture authorized")
        }
        val session = OwlPhoneSession(host(0), adapter, { _, _, _ -> error("No model authorized") },
            { error("No task owner needed for distribution rejection") }, { 0L }, capture)
        val result = session.run(OwlTaskConsent("example.app", "Read screen", 1, 10), listOf(com.unoone.agent.NativeDeviceGoal.ReadScreen("example.app")))
        assertEquals(DeviceOutcomeStatus.NEEDS_USER, result.status)
        assertEquals(DistributionPolicy.RESTRICTED_REASON, result.reason)
    }
}
