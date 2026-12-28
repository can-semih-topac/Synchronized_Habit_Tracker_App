/*
 * Copyright (C) 2026 Can Semih Topaç
 *
 * This file is part of Alışkanlık+, which is based on Loop Habit Tracker.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.isoron.uhabits.core.sync

/**
 * Last known value of one piece of data, such as the name of a habit or the checkmark of one day.
 * When two devices disagree, the greatest register wins.
 *
 * @param value current value, or null if the data was deleted
 * @param time when the value was written, in milliseconds. Always greater than any time that the
 * device had seen before, so that clocks that are wrong do not make newer changes disappear.
 * @param device device that wrote the value; only used to break ties
 */
data class Register(val value: String?, val time: Long, val device: String) : Comparable<Register> {
    override fun compareTo(other: Register): Int =
        compareValuesBy(this, other, { it.time }, { it.device }, { it.value ?: "" })
}

class UnsupportedSyncFormatException(message: String) : Exception(message)

/** Text representation of the registers, as stored in the file of each device. */
object SyncFormat {
    private const val HEADER = "aliskanlikplus-sync"
    private const val VERSION = 1

    fun encode(registers: Map<String, Register>): String = buildString {
        append(HEADER).append('\t').append(VERSION).append('\n')
        for (key in registers.keys.sorted()) {
            val register = registers.getValue(key)
            append(key).append('\t').append(register.time).append('\t').append(register.device)
            if (register.value != null) append('\t').append(escape(register.value))
            append('\n')
        }
    }

    fun decode(text: String): Map<String, Register> {
        val lines = text.split('\n')
        val header = lines.first().split('\t')
        if (header.size < 2 || header[0] != HEADER) throw UnsupportedSyncFormatException("Not a sync file")
        val version = header[1].toIntOrNull()
        if (version != VERSION) throw UnsupportedSyncFormatException("Unknown version: ${header[1]}")
        val result = HashMap<String, Register>()
        for (i in 1 until lines.size) {
            if (lines[i].isEmpty()) continue
            val parts = lines[i].split('\t')
            if (parts.size < 3) throw UnsupportedSyncFormatException("Invalid line: $i")
            result[parts[0]] = Register(
                value = parts.getOrNull(3)?.let { unescape(it) },
                time = parts[1].toLong(),
                device = parts[2]
            )
        }
        return result
    }

    private fun escape(text: String) = text
        .replace("\\", "\\\\")
        .replace("\t", "\\t")
        .replace("\n", "\\n")

    private fun unescape(text: String): String {
        if ('\\' !in text) return text
        return buildString {
            var i = 0
            while (i < text.length) {
                val c = text[i++]
                if (c != '\\' || i == text.length) {
                    append(c)
                } else {
                    when (val next = text[i++]) {
                        't' -> append('\t')
                        'n' -> append('\n')
                        else -> append(next)
                    }
                }
            }
        }
    }
}

/** Returns the winning register for each key. */
fun mergeRegisters(states: List<Map<String, Register>>): Map<String, Register> {
    val result = HashMap<String, Register>()
    for (state in states) {
        for ((key, register) in state) {
            val current = result[key]
            if (current == null || register > current) result[key] = register
        }
    }
    return result
}
