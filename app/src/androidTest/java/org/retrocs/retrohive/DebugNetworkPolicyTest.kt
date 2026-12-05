package org.retrocs.retrohive

import android.security.NetworkSecurityPolicy
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DebugNetworkPolicyTest {
    @Test
    fun onlyEmulatorHostPermitsCleartext() {
        val policy = NetworkSecurityPolicy.getInstance()
        assertTrue(policy.isCleartextTrafficPermitted("10.0.2.2"))
        assertFalse(policy.isCleartextTrafficPermitted("10.0.2.3"))
        assertFalse(policy.isCleartextTrafficPermitted("retrohive.example"))
    }
}
