package app.gimbaltrack

/**
 * Pacote de movimento do gimbal (14 bytes), extraído do TrackProtocol do app base:
 * AA 55 0C 00 00 CMD [A_hi A_lo] [B_hi B_lo] 00 00 CHK FF
 * CHK = soma dos bytes 2..11 (& 0xFF). Valores A/B: inteiros de 16 bits em -510..510.
 */
object Protocol {
    fun frame(cmd: Int, a: Int, b: Int): ByteArray {
        val x = a.coerceIn(-510, 510)
        val y = b.coerceIn(-510, 510)
        val f = ByteArray(14)
        f[0] = 0xAA.toByte()
        f[1] = 0x55
        f[2] = 0x0C
        f[5] = cmd.toByte()
        f[6] = (x shr 8).toByte()
        f[7] = x.toByte()
        f[8] = (y shr 8).toByte()
        f[9] = y.toByte()
        var sum = 0
        for (i in 2..11) sum += f[i].toInt() and 0xFF
        f[12] = sum.toByte()
        f[13] = 0xFF.toByte()
        return f
    }

    fun hex(f: ByteArray): String = f.joinToString("") { "%02x".format(it) }

    /** Os dois vetores de teste vêm do autoteste do app base. */
    fun selfTest(): Boolean =
        hex(frame(0x64, 0, 0)) == "aa550c00006400000000000070ff" &&
            hex(frame(0x64, 1, -1)) == "aa550c0000640001ffff00006fff"
}
