package com.example.hans

object BeltHapticCommands {
    const val BACK = 0x01
    const val FRONT = 0x02
    const val RIGHT = 0x04
    const val DOWN = 0x08
    const val TOP = 0x10
    const val LEFT = 0x20
    const val ALL_MOTORS = 0x3F

    fun pulseCommand(
        motorMask: Int,
        intensity: Int,
        durationMs: Int,
        pulsePeriodMs: Int = durationMs
    ): ByteArray {
        val duration = durationMs.coerceIn(1, 0xFFFF)
        val pulsePeriod = pulsePeriodMs.coerceIn(1, 0xFFFF)
        val level = intensity.coerceIn(0, 100)

        return byteArrayOf(
            0x40,
            0x01,
            0x00,
            (motorMask and 0xFF).toByte(),
            ((motorMask ushr 8) and 0xFF).toByte(),
            level.toByte(),
            (duration and 0xFF).toByte(),
            ((duration ushr 8) and 0xFF).toByte(),
            0x01,
            0x01,
            (pulsePeriod and 0xFF).toByte(),
            ((pulsePeriod ushr 8) and 0xFF).toByte(),
            (duration and 0xFF).toByte(),
            ((duration ushr 8) and 0xFF).toByte(),
            0x00,
            0x00,
            0x00
        )
    }

    fun stopCommand(): ByteArray = byteArrayOf(0x30, 0xFF.toByte())
}
