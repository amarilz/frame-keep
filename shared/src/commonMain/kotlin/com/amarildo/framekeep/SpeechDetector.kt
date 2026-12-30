package com.amarildo.framekeep

import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh
import okio.Buffer

/** Silero VAD's 16 kHz network. Each scanner owns its recurrent state and 64-sample context. */
internal class SpeechDetector(private val weights: FloatArray) {
    private val input = FloatArray(640)
    private val spectrum = FloatArray(4 * 129)
    private val first = FloatArray(4 * 128)
    private val second = FloatArray(2 * 64)
    private val third = FloatArray(64)
    private val encoded = FloatArray(128)
    private val hidden = FloatArray(128)
    private val cell = FloatArray(128)
    private val gates = FloatArray(512)

    fun probability(frame: FloatArray): Float {
        require(frame.size == 512)
        frame.copyInto(input, 64)
        for (i in 0 until 64) input[576 + i] = input[574 - i]
        for (time in 0 until 4) {
            for (bin in 0 until 129) {
                val real = dot(input, time * 128, bin * 256, 256)
                val imaginary = dot(input, time * 128, (bin + 129) * 256, 256)
                spectrum[time * 129 + bin] = sqrt(real * real + imaginary * imaginary)
            }
        }
        frame.copyInto(input, 0, 448)
        var offset = 258 * 256
        offset = convolve(spectrum, 129, first, 128, 1, offset)
        offset = convolve(first, 128, second, 64, 2, offset)
        offset = convolve(second, 64, third, 64, 2, offset)
        offset = convolve(third, 64, encoded, 128, 1, offset)

        val recurrent = offset + 512 * 128
        val biases = recurrent + 512 * 128
        for (i in gates.indices) {
            gates[i] = dot(encoded, 0, offset + i * 128, 128) + weights[biases + i] +
                dot(hidden, 0, recurrent + i * 128, 128) + weights[biases + 512 + i]
        }
        val projection = biases + 1024
        var score = weights[projection + 128]
        for (i in hidden.indices) {
            cell[i] = sigmoid(gates[128 + i]) * cell[i] + sigmoid(gates[i]) * tanh(gates[256 + i])
            hidden[i] = sigmoid(gates[384 + i]) * tanh(cell[i])
            score += maxOf(0f, hidden[i]) * weights[projection + i]
        }
        return sigmoid(score)
    }

    private fun convolve(source: FloatArray, channels: Int, output: FloatArray, filters: Int,
                         stride: Int, offset: Int): Int {
        val bias = offset + filters * 3 * channels
        for (time in 0 until output.size / filters) {
            for (filter in 0 until filters) {
                var value = weights[bias + filter]
                for (tap in 0..2) {
                    val index = time * stride + tap - 1
                    if (index in 0 until source.size / channels) {
                        value += dot(source, index * channels, offset + (filter * 3 + tap) * channels, channels)
                    }
                }
                output[time * filters + filter] = maxOf(0f, value)
            }
        }
        return bias + filters
    }

    private fun dot(source: FloatArray, start: Int, offset: Int, count: Int): Float {
        var sum = 0f
        for (i in 0 until count) sum += source[start + i] * weights[offset + i]
        return sum
    }

    private fun sigmoid(x: Float) = 1f / (1f + exp(-x))

    companion object {
        fun weights(bytes: ByteArray): FloatArray {
            require(bytes.size == 309633 * 4)
            val buffer = Buffer().write(bytes)
            return FloatArray(309633) { Float.fromBits(buffer.readIntLe()) }
        }
    }
}
