package com.soundlink.app.audio

/**
 * Zero-lookahead stereo IMA-ADPCM codec for 10ms fixed-size blocks (480 stereo pairs).
 * Block wire format:
 *   [2B leftPredictor LE][1B leftIndex][2B rightPredictor LE][1B rightIndex][480B nibble pairs]
 *   Total = 486 bytes per 10ms (~388 kbps) vs 1920 bytes raw PCM (~1536 kbps) -> ~4x bandwidth reduction.
 * Each block is self-contained so skipping stale blocks for low-latency catchup causes zero drift or clicks.
 */
object ImaAdpcmCodec {

    const val HEADER_SIZE = 6
    const val BLOCK_BYTES = HEADER_SIZE + AudioConfig.SAMPLES_PER_FRAME // 486 bytes

    private val INDEX_TABLE = intArrayOf(
        -1, -1, -1, -1, 2, 4, 6, 8,
        -1, -1, -1, -1, 2, 4, 6, 8
    )

    private val STEP_TABLE = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
        19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
        50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
        337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
        876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
        2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
        5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
        15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    )

    // Precomputed (idx << 4 | code) -> signed predictor delta and clamped next index.
    // Eliminates data-dependent branch mispredictions in both encodeBlock and decodeBlock.
    private val DELTA_TABLE = IntArray(89 * 16) { key ->
        val step = STEP_TABLE[key ushr 4]
        val code = key and 0x0F
        var delta = step shr 3
        if ((code and 4) != 0) delta += step
        if ((code and 2) != 0) delta += step shr 1
        if ((code and 1) != 0) delta += step shr 2
        if ((code and 8) != 0) -delta else delta
    }

    private val NEXT_INDEX_TABLE = IntArray(89 * 16) { key ->
        val idx = key ushr 4
        val code = key and 0x0F
        (idx + INDEX_TABLE[code]).coerceIn(0, 88)
    }

    class Encoder {
        private var leftPred = 0
        private var leftIdx = 0
        private var rightPred = 0
        private var rightIdx = 0

        fun encodeBlock(pcm: ByteArray, outBlock: ByteArray) {
            var lPred = leftPred
            var lIdx = leftIdx
            var rPred = rightPred
            var rIdx = rightIdx

            outBlock[0] = (lPred and 0xFF).toByte()
            outBlock[1] = ((lPred shr 8) and 0xFF).toByte()
            outBlock[2] = lIdx.toByte()
            outBlock[3] = (rPred and 0xFF).toByte()
            outBlock[4] = ((rPred shr 8) and 0xFF).toByte()
            outBlock[5] = rIdx.toByte()

            val stepTable = STEP_TABLE
            val nextIndexTable = NEXT_INDEX_TABLE
            var pcmOff = 0
            var outOff = HEADER_SIZE
            for (i in 0 until AudioConfig.SAMPLES_PER_FRAME) {
                val leftSample = (pcm[pcmOff].toInt() and 0xFF) or (pcm[pcmOff + 1].toInt() shl 8)
                val rightSample = (pcm[pcmOff + 2].toInt() and 0xFF) or (pcm[pcmOff + 3].toInt() shl 8)
                pcmOff += 4

                // Encode left
                val lStep = stepTable[lIdx]
                var lDiff = leftSample - lPred
                var lCode = 0
                if (lDiff < 0) {
                    lCode = 8
                    lDiff = -lDiff
                }
                var lDelta = lStep shr 3
                if (lDiff >= lStep) {
                    lCode = lCode or 4
                    lDiff -= lStep
                    lDelta += lStep
                }
                val lHalf = lStep shr 1
                if (lDiff >= lHalf) {
                    lCode = lCode or 2
                    lDiff -= lHalf
                    lDelta += lHalf
                }
                val lQuarter = lStep shr 2
                if (lDiff >= lQuarter) {
                    lCode = lCode or 1
                    lDelta += lQuarter
                }
                lPred = if ((lCode and 8) != 0) lPred - lDelta else lPred + lDelta
                if (lPred > 32767) lPred = 32767 else if (lPred < -32768) lPred = -32768
                lIdx = nextIndexTable[(lIdx shl 4) or lCode]

                // Encode right
                val rStep = stepTable[rIdx]
                var rDiff = rightSample - rPred
                var rCode = 0
                if (rDiff < 0) {
                    rCode = 8
                    rDiff = -rDiff
                }
                var rDelta = rStep shr 3
                if (rDiff >= rStep) {
                    rCode = rCode or 4
                    rDiff -= rStep
                    rDelta += rStep
                }
                val rHalf = rStep shr 1
                if (rDiff >= rHalf) {
                    rCode = rCode or 2
                    rDiff -= rHalf
                    rDelta += rHalf
                }
                val rQuarter = rStep shr 2
                if (rDiff >= rQuarter) {
                    rCode = rCode or 1
                    rDelta += rQuarter
                }
                rPred = if ((rCode and 8) != 0) rPred - rDelta else rPred + rDelta
                if (rPred > 32767) rPred = 32767 else if (rPred < -32768) rPred = -32768
                rIdx = nextIndexTable[(rIdx shl 4) or rCode]

                outBlock[outOff++] = (lCode or (rCode shl 4)).toByte()
            }

            leftPred = lPred
            leftIdx = lIdx
            rightPred = rPred
            rightIdx = rIdx
        }
    }

    fun decodeBlock(block: ByteArray, outPcm: ByteArray) {
        var leftPred = (block[0].toInt() and 0xFF) or (block[1].toInt() shl 8)
        var leftIdx = block[2].toInt() and 0xFF
        if (leftIdx > 88) leftIdx = 88
        var rightPred = (block[3].toInt() and 0xFF) or (block[4].toInt() shl 8)
        var rightIdx = block[5].toInt() and 0xFF
        if (rightIdx > 88) rightIdx = 88

        val deltaTable = DELTA_TABLE
        val nextIndexTable = NEXT_INDEX_TABLE
        var inOff = HEADER_SIZE
        var pcmOff = 0
        for (i in 0 until AudioConfig.SAMPLES_PER_FRAME) {
            val packed = block[inOff++].toInt() and 0xFF
            val lKey = (leftIdx shl 4) or (packed and 0x0F)
            val rKey = (rightIdx shl 4) or (packed ushr 4)

            leftPred += deltaTable[lKey]
            if (leftPred > 32767) leftPred = 32767 else if (leftPred < -32768) leftPred = -32768
            leftIdx = nextIndexTable[lKey]

            rightPred += deltaTable[rKey]
            if (rightPred > 32767) rightPred = 32767 else if (rightPred < -32768) rightPred = -32768
            rightIdx = nextIndexTable[rKey]

            outPcm[pcmOff++] = (leftPred and 0xFF).toByte()
            outPcm[pcmOff++] = ((leftPred shr 8) and 0xFF).toByte()
            outPcm[pcmOff++] = (rightPred and 0xFF).toByte()
            outPcm[pcmOff++] = ((rightPred shr 8) and 0xFF).toByte()
        }
    }
}
