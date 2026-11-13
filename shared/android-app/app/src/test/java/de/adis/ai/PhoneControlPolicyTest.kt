package de.adis.ai
import org.junit.Assert.*
import org.junit.Test

class PhoneControlPolicyTest {
    @Test fun fiveDeliberateTapsUnlock(){val gate=HiddenTapGate();repeat(4){assertFalse(gate.tap(1000L+it*100))};assertTrue(gate.tap(1500));assertFalse(gate.tap(1600))}
    @Test fun slowTapsReset(){val gate=HiddenTapGate();repeat(4){assertFalse(gate.tap(1000L+it*100))};assertFalse(gate.tap(9000))}
    @Test fun transferLimitIsPerFile920MiB(){assertEquals(964689920L,TransferLimits.FILE_BYTES)}
}
