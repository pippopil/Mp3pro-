package com.tohsoft.music.audio

import com.tohsoft.music.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlobalAudioSessionInterceptorTest {

    @Test
    fun carFlavor_android51To90_bypassOn_blocksAllAudioEffectConflictsAndSuppressesReceiver() {
        val legacyApis = listOf(22, 23, 24, 25, 26, 27, 28)
        for (api in legacyApis) {
            val decision = GlobalAudioSessionInterceptor.evaluateDecision(
                isCarFlavor = true,
                sdkInt = api,
                userBypassPref = true,
                userExplicitlySet = false,
                detectedExternalEq = false
            )
            assertTrue("API $api: bypass must be active", decision.bypassActive)
            assertFalse("API $api: hardware AudioEffect must be blocked", decision.allowHardwareAudioEffect)
            assertFalse("API $api: outbound session broadcast must be blocked", decision.allowOutboundSessionBroadcast)
            assertTrue("API $api: incoming external broadcast must be blocked", decision.blockIncomingExternalSessionBroadcast)
            assertTrue("API $api: manifest AudioSessionReceiver must be suppressed", decision.suppressManifestReceiver)
        }
    }

    @Test
    fun carFlavor_bypassSwitchOff_restoresHardwareEffectsAndReceiver() {
        val decision = GlobalAudioSessionInterceptor.evaluateDecision(
            isCarFlavor = true,
            sdkInt = 28,
            userBypassPref = false,
            userExplicitlySet = true,
            detectedExternalEq = true
        )
        assertFalse(decision.bypassActive)
        assertTrue(decision.allowHardwareAudioEffect)
        assertTrue(decision.allowOutboundSessionBroadcast)
        assertFalse(decision.blockIncomingExternalSessionBroadcast)
        assertFalse(decision.suppressManifestReceiver)
    }

    @Test
    fun carFlavor_android10Plus_keepsBypassWithoutSuppressingManifestReceiver() {
        val decision = GlobalAudioSessionInterceptor.evaluateDecision(
            isCarFlavor = true,
            sdkInt = 29,
            userBypassPref = true,
            userExplicitlySet = false,
            detectedExternalEq = false
        )
        assertTrue(decision.bypassActive)
        assertFalse(decision.allowHardwareAudioEffect)
        assertFalse(decision.allowOutboundSessionBroadcast)
        assertTrue(decision.blockIncomingExternalSessionBroadcast)
        assertFalse(decision.suppressManifestReceiver)
    }

    @Test
    fun standardFlavor_withoutExternalEqOrUserToggle_doesNotActivateBypass() {
        val decision = GlobalAudioSessionInterceptor.evaluateDecision(
            isCarFlavor = false,
            sdkInt = 34,
            userBypassPref = true,
            userExplicitlySet = false,
            detectedExternalEq = false
        )
        assertFalse(decision.bypassActive)
        assertTrue(decision.allowHardwareAudioEffect)
        assertTrue(decision.allowOutboundSessionBroadcast)
        assertFalse(decision.blockIncomingExternalSessionBroadcast)
        assertFalse(decision.suppressManifestReceiver)
    }

    @Test
    fun standardFlavor_withExternalEqDetected_activatesBypassWithoutManifestSuppression() {
        val decision = GlobalAudioSessionInterceptor.evaluateDecision(
            isCarFlavor = false,
            sdkInt = 34,
            userBypassPref = true,
            userExplicitlySet = false,
            detectedExternalEq = true
        )
        assertTrue(decision.bypassActive)
        assertFalse(decision.allowHardwareAudioEffect)
        assertFalse(decision.allowOutboundSessionBroadcast)
        assertTrue(decision.blockIncomingExternalSessionBroadcast)
        assertFalse(decision.suppressManifestReceiver)
    }

    @Test
    fun compiledFlavorPolicyMatchesBuildConfig() {
        assertEquals(BuildConfig.ENABLE_CAR_AUDIO_INTERCEPTOR, FlavorAudioSessionPolicy.IS_CAR_INTERCEPTOR_ENABLED)
        assertEquals(BuildConfig.CAR_AUDIO_BYPASS_DEFAULT, FlavorAudioSessionPolicy.DEFAULT_BYPASS_ENABLED)
        if (BuildConfig.IS_CAR_EDITION) {
            assertTrue(FlavorAudioSessionPolicy.isLegacyHeadUnitApi(22))
            assertTrue(FlavorAudioSessionPolicy.isLegacyHeadUnitApi(28))
            assertFalse(FlavorAudioSessionPolicy.isLegacyHeadUnitApi(29))
            assertTrue(FlavorAudioSessionPolicy.shouldSuppressManifestReceiverWhenBypassed(28))
        } else {
            assertFalse(FlavorAudioSessionPolicy.isLegacyHeadUnitApi(28))
            assertFalse(FlavorAudioSessionPolicy.shouldSuppressManifestReceiverWhenBypassed(28))
        }
    }
}
