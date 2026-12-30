package com.stt.data.download

/**
 * Minimal JSON reader/writer — only what the activation manifest format
 * needs, with no third-party serialization dependency (AGENTS.md §9: no
 * silent dependency additions). [parse] is strict and total: any malformed
 * input yields null instead of throwing, so callers can treat unparsable
 * text as corrupt data.
 */
internal object MiniJson {
    /** A parsed JSON value. */
    sealed interface Value {
        data class Str(
            val value: String,
        ) : Value

        data class Number(
            val value: Double,
        ) : Value

        data class Bool(
            val value: Boolean,
        ) : Value

        data object Null : Value

        data class Arr(
            val values: List<Value>,
        ) : Value

        data class Obj(
            val members: Map<String, Value>,
        ) : Value
    }

    /**
     * Parses [text] into a [Value], or null when the text is not valid JSON
     * (unterminated tokens, bad escapes, trailing content, ...).
     */
    fun parse(text: String): Value? {
        val reader = Reader(text)
        val value = reader.readValue() ?: return null
        reader.skipWhitespace()
        return if (reader.isAtEnd()) value else null
    }

    /** Encodes [value] as a quoted, escaped JSON string. */
    fun encodeString(value: String): String =
        buildString {
            append('"')
            value.forEach { char ->
                when {
                    char == '"' -> append("\\\"")
                    char == '\\' -> append("\\\\")
                    char == '\n' -> append("\\n")
                    char == '\r' -> append("\\r")
                    char == '\t' -> append("\\t")
                    char < ' ' -> append("\\u%04x".format(char.code))
                    else -> append(char)
                }
            }
            append('"')
        }

    private class Reader(
        private val text: String,
    ) {
        private var index = 0

        fun isAtEnd(): Boolean = index >= text.length

        fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) {
                index += 1
            }
        }

        fun readValue(): Value? {
            skipWhitespace()
            if (isAtEnd()) return null
            return when (val char = text[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()?.let(Value::Str)
                't' -> readLiteral("true", Value.Bool(true))
                'f' -> readLiteral("false", Value.Bool(false))
                'n' -> readLiteral("null", Value.Null)
                else -> readNumber()
            }
        }

        private fun readObject(): Value.Obj? {
            index += 1 // consume '{'
            val members = mutableMapOf<String, Value>()
            skipWhitespace()
            if (!isAtEnd() && text[index] == '}') {
                index += 1
                return Value.Obj(members)
            }
            while (true) {
                skipWhitespace()
                val key = readString() ?: return null
                skipWhitespace()
                if (isAtEnd() || text[index] != ':') return null
                index += 1
                val value = readValue() ?: return null
                members[key] = value
                skipWhitespace()
                if (isAtEnd()) return null
                when (text[index]) {
                    ',' -> {
                        index += 1
                    }

                    '}' -> {
                        index += 1
                        return Value.Obj(members)
                    }

                    else -> {
                        return null
                    }
                }
            }
        }

        private fun readArray(): Value.Arr? {
            index += 1 // consume '['
            val values = mutableListOf<Value>()
            skipWhitespace()
            if (!isAtEnd() && text[index] == ']') {
                index += 1
                return Value.Arr(values)
            }
            while (true) {
                val value = readValue() ?: return null
                values += value
                skipWhitespace()
                if (isAtEnd()) return null
                when (text[index]) {
                    ',' -> {
                        index += 1
                    }

                    ']' -> {
                        index += 1
                        return Value.Arr(values)
                    }

                    else -> {
                        return null
                    }
                }
            }
        }

        private fun readString(): String? {
            if (isAtEnd() || text[index] != '"') return null
            index += 1
            val builder = StringBuilder()
            while (true) {
                if (isAtEnd()) return null
                when (val char = text[index]) {
                    '"' -> {
                        index += 1
                        return builder.toString()
                    }

                    '\\' -> {
                        index += 1
                        if (isAtEnd()) return null
                        when (val escaped = text[index]) {
                            '"' -> {
                                builder.append('"')
                            }

                            '\\' -> {
                                builder.append('\\')
                            }

                            '/' -> {
                                builder.append('/')
                            }

                            'b' -> {
                                builder.append('\b')
                            }

                            'f' -> {
                                builder.append('\u000c')
                            }

                            'n' -> {
                                builder.append('\n')
                            }

                            'r' -> {
                                builder.append('\r')
                            }

                            't' -> {
                                builder.append('\t')
                            }

                            'u' -> {
                                if (index + 4 >= text.length) return null
                                val hex = text.substring(index + 1, index + 5)
                                val code = hex.toIntOrNull(16) ?: return null
                                builder.append(code.toChar())
                                index += 4
                            }

                            else -> {
                                return null
                            }
                        }
                        index += 1
                    }

                    else -> {
                        builder.append(char)
                        index += 1
                    }
                }
            }
        }

        private fun <T> readLiteral(
            literal: String,
            value: T,
        ): T? {
            if (!text.startsWith(literal, index)) return null
            index += literal.length
            return value
        }

        private fun readNumber(): Value.Number? {
            val start = index
            if (!isAtEnd() && text[index] == '-') index += 1
            var digits = 0
            while (!isAtEnd() && text[index].isDigit()) {
                index += 1
                digits += 1
            }
            if (!isAtEnd() && text[index] == '.') {
                index += 1
                while (!isAtEnd() && text[index].isDigit()) {
                    index += 1
                    digits += 1
                }
            }
            if (digits == 0) return null
            if (!isAtEnd() && (text[index] == 'e' || text[index] == 'E')) {
                index += 1
                if (!isAtEnd() && (text[index] == '+' || text[index] == '-')) index += 1
                var exponentDigits = 0
                while (!isAtEnd() && text[index].isDigit()) {
                    index += 1
                    exponentDigits += 1
                }
                if (exponentDigits == 0) return null
            }
            return text.substring(start, index).toDoubleOrNull()?.let(Value::Number)
        }
    }
}
