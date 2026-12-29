package com.stt.data.download

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** JVM tests for the minimal JSON reader/writer. No network, no files. */
class MiniJsonTest {
    @Test
    fun parse_nestedObjectWithArray_roundTrips() {
        val parsed =
            MiniJson.parse(
                """{"a":1,"b":[true,false,null],"c":{"d":"e"}}""",
            )

        assertThat(parsed).isInstanceOf(MiniJson.Value.Obj::class.java)
        val obj = parsed as MiniJson.Value.Obj
        assertThat(obj.members["a"]).isEqualTo(MiniJson.Value.Number(1.0))
        assertThat(obj.members["b"])
            .isEqualTo(MiniJson.Value.Arr(listOf(MiniJson.Value.Bool(true), MiniJson.Value.Bool(false), MiniJson.Value.Null)))
        assertThat((obj.members["c"] as MiniJson.Value.Obj).members["d"]).isEqualTo(MiniJson.Value.Str("e"))
    }

    @Test
    fun parse_escapesAndUnicodeDecode() {
        val parsed = MiniJson.parse(""""a\"b\\c\nd\té"""")

        assertThat(parsed).isEqualTo(MiniJson.Value.Str("a\"b\\c\nd\té"))
    }

    @Test
    fun parse_numbersAndLiterals() {
        assertThat(MiniJson.parse("-12.5")).isEqualTo(MiniJson.Value.Number(-12.5))
        assertThat(MiniJson.parse("1e3")).isEqualTo(MiniJson.Value.Number(1000.0))
        assertThat(MiniJson.parse("true")).isEqualTo(MiniJson.Value.Bool(true))
        assertThat(MiniJson.parse("null")).isEqualTo(MiniJson.Value.Null)
    }

    @Test
    fun parse_malformedInputs_returnNull() {
        val malformed =
            listOf(
                "",
                "   ",
                "{",
                """{"a":}""",
                """{"a":1}extra""",
                "[1,]",
                "\"unterminated",
                """{"a":1,}""",
                "tru",
                "-",
                """{"a":"\q"}""",
            )

        malformed.forEach { input ->
            assertThat(MiniJson.parse(input)).isNull()
        }
    }

    @Test
    fun encodeString_escapesSpecialCharacters() {
        val encoded = MiniJson.encodeString("a\"b\\c\nd\te\u0001f")

        assertThat(encoded).isEqualTo("\"a\\\"b\\\\c\\nd\\te\\u0001f\"")
    }
}
