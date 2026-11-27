package com.example.hans

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class BeltHapticCommandsTest {
    @Test
    fun verifiedMotorMasksMatchPhysicalMapping() {
        assertEquals(0x01, BeltHapticCommands.BACK)
        assertEquals(0x02, BeltHapticCommands.FRONT)
        assertEquals(0x04, BeltHapticCommands.RIGHT)
        assertEquals(0x08, BeltHapticCommands.DOWN)
        assertEquals(0x10, BeltHapticCommands.TOP)
        assertEquals(0x20, BeltHapticCommands.LEFT)
        assertEquals(0x3F, BeltHapticCommands.ALL_MOTORS)
    }

    @Test
    fun pulseCommandUsesBeltBinaryMaskPacketLayout() {
        assertArrayEquals(
            byteArrayOf(
                0x40, 0x01, 0x00, 0x20, 0x00, 75,
                0xF4.toByte(), 0x01, 0x01, 0x01, 0xF4.toByte(),
                0x01, 0xF4.toByte(), 0x01, 0, 0, 0
            ),
            BeltHapticCommands.pulseCommand(
                motorMask = BeltHapticCommands.LEFT,
                intensity = 75,
                durationMs = 500
            )
        )
    }
}
