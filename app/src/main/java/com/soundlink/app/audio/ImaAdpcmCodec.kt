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

    class Encoder {
        private var leftPred = 0
        private var leftIdx = 0
        private var rightPred = 0
        private var rightIdx = 0

        fun encodeBlock(pcm: ByteArray, outBlock: ByteArray) {
            outBlock[0] = (leftPred and 0xFF).toByte()
            outBlock[1] = ((leftPred shr 8) and 0xFF).toByte()
            outBlock[2] = leftIdx.toByte()
            outBlock[3] = (rightPred and 0xFF).toByte()
            outBlock[4] = ((rightPred shr 8) and 0xFF).toByte()
            outBlock[5] = rightIdx.toByte()

            var pcmOff = 0
            var outOff = HEADER_SIZE
            for (i in 0 until AudioConfig.SAMPLES_PER_FRAME) {
                val leftSample = (pcm[pcmOff].toInt() and 0xFF) or (pcm[pcmOff + 1].toInt() shl 8)
                val rightSample = (pcm[pcmOff + 2].toInt() and 0xFF) or (pcm[pcmOff + 3].toInt() shl 8)
                pcmOff += 4

                val lCode = encodeSample(leftSample, isLeft = true)
                val rCode = encodeSample(rightSample, isLeft = false)
                outBlock[outOff++] = ((lCode and 0x0F) or ((rCode and 0x0F) shl 4)).toByte()
            }
        }

        private fun encodeSample(sample: Int, isLeft: Boolean): Int {
            var pred = if (isLeft) leftPred else rightPred
            var idx = if (isLeft) leftIdx else rightIdx
            val step = STEP_TABLE[idx]
            var diff = sample - pred
            var code = 0
            if (diff < 0) {
                code = 8
                diff = -diff
            }
            var delta = step shr 3
            if (diff >= step) {
                code = code or 4
                diff -= step
                delta += step
            }
            val halfStep = step shr 1
            if (diff >= halfStep) {
                code = code or 2
                diff -= halfStep
                delta += halfStep
            }
            val quarterStep = step shr 2
            if (diff >= quarterStep) {
                code = code or 1
                delta += quarterStep
            }
            pred = if ((code and 8) != 0) pred - delta else pred + delta
            pred = pred.coerceIn(-32768, 32767)
            idx = (idx + INDEX_TABLE[code]).coerceIn(0, 88)

            if (isLeft) {
                leftPred = pred
                leftIdx = idx
            } else {
                rightPred = pred
                rightIdx = idx
            }
            return code
        }
    }

    fun decodeBlock(block: ByteArray, outPcm: ByteArray) {
        var leftPred = (block[0].toInt() and 0xFF) or (block[1].toInt() shl 8)
        var leftIdx = (block[2].toInt() and 0xFF).coerceIn(0, 88)
        var rightPred = (block[3].toInt() and 0xFF) or (block[4].toInt() shl 8)
        var rightIdx = (block[5].toInt() and 0xFF).coerceIn(0, 88)

        var inOff = HEADER_SIZE
        var pcmOff = 0
        for (i in 0 until AudioConfig.SAMPLES_PER_FRAME) {
            val packed = block[inOff++].toInt() and 0xFF
            val lCode = packed and 0x0F
            val rCode = (packed ushr 4) and 0x0F

            // Decode left
            run {
                val step = STEP_TABLE[leftIdx]
                var delta = step shr 3
                if ((lCode and 4) != 0) delta += step
                if ((lCode and 2) != 0) delta += step shr 1
                if ((lCode and 1) != 0) delta += step shr 2
                leftPred = (if ((lCode and 8) != 0) leftPred - delta else leftPred + delta)
                    .coerceIn(-32768, 32767)
                leftIdx = (leftIdx + INDEX_TABLE[lCode]).coerceIn(0, 88)
            }

            // Decode right
            run {
                val step = STEP_TABLE[rightIdx]
                var delta = step shr 3
                if ((rCode and 4) != 0) delta += step
                if ((rCode and 2) != 0) delta += step shr 1
                if ((rCode and 1) != 0) delta += step shr 2
                rightPred = (if ((rCode and 8) != 0) rightPred - delta else rightPred + delta)
                    .coerceIn(-32768, 32767)
                rightIdx = (rightIdx + INDEX_TABLE[rCode]).coerceIn(0, 88)
            }

            outPcm[pcmOff++] = (leftPred and 0xFF).toByte()
            outPcm[pcmOff++] = ((leftPred shr 8) and 0xFF).toByte()
            outPcm[pcmOff++] = (rightPred and 0xFF).toByte()
            outPcm[pcmOff++] = ((rightPred shr 8) and 0xFF).toByte()
        }
    }
}
