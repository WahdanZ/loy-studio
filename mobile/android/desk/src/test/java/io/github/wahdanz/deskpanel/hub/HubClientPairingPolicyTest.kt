package io.github.wahdanz.deskpanel.hub

import io.github.wahdanz.deskpanel.security.SpkiSas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Negative & positive regression tests for strict TLS/SAS pairing policy:
 * - No automatic HTTPS -> HTTP downgrade.
 * - Legacy HTTP compatibility mode refuses https:// targets and already-securely-paired hosts.
 * - SAS verification binds joinId + SPKI + clientNonce + serverNonce and rejects tampering.
 */
class HubClientPairingPolicyTest {

    @Test
    fun legacyHttpRefusesExplicitHttpsTarget() {
        val err = PairingTransportPolicy.validateLegacyHttpPairing(
            rawAddress = "https://192.168.1.10:18429",
            savedSecureHub = { false },
        )
        assertNotNull(err)
        assertTrue(err!!.contains("Refused", ignoreCase = true))
    }

    @Test
    fun legacyHttpRefusesAlreadySecurelyPairedHost() {
        val err = PairingTransportPolicy.validateLegacyHttpPairing(
            rawAddress = "192.168.1.10:18429",
            savedSecureHub = { httpsBase -> httpsBase == "https://192.168.1.10:18429" },
        )
        assertNotNull(err)
        assertTrue(err!!.contains("already securely paired", ignoreCase = true))
    }

    @Test
    fun legacyHttpRefusesAlreadySecurelyPairedHostWithDefaultPort() {
        val err = PairingTransportPolicy.validateLegacyHttpPairing(
            rawAddress = "192.168.1.10",
            savedSecureHub = { httpsBase -> httpsBase == "https://192.168.1.10:18420" },
        )
        assertNotNull(err)
        assertTrue(err!!.contains("already securely paired", ignoreCase = true))
    }

    @Test
    fun legacyHttpAllowsExplicitUnpairedPlaintextTarget() {
        val err = PairingTransportPolicy.validateLegacyHttpPairing(
            rawAddress = "192.168.1.10:18420",
            savedSecureHub = { false },
        )
        assertNull(err)
    }

    @Test
    fun legacyHttpRejectsBlankAddress() {
        val err = PairingTransportPolicy.validateLegacyHttpPairing(
            rawAddress = "   ",
            savedSecureHub = { false },
        )
        assertNotNull(err)
    }

    @Test
    fun sasTrustEstablishmentBindsSpkiAndRejectsMitmSubstitution() {
        val joinId = "join_hw_val_01"
        val legitSpki = "sha256/TestHubSpkiPinExample1234567890abcdef123456="
        val attackerSpki = "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        val clientNonce = SpkiSas.generateClientNonce()
        val serverNonce = "srv_nonce_99887766"

        val expectedSas = SpkiSas.compute(joinId, legitSpki, clientNonce, serverNonce)
        assertEquals(6, expectedSas.length)
        assertTrue(expectedSas.all { it.isDigit() })

        // Same inputs produce deterministic 6-digit SAS
        assertEquals(expectedSas, SpkiSas.compute(joinId, legitSpki, clientNonce, serverNonce))

        // Substituted SPKI (MITM) or tampered nonce MUST NOT match
        assertNotEquals(expectedSas, SpkiSas.compute(joinId, attackerSpki, clientNonce, serverNonce))
        assertNotEquals(expectedSas, SpkiSas.compute(joinId, legitSpki, clientNonce, "tampered_nonce"))
    }
}
