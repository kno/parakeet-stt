package com.stt.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Scaffold test proving `:core` unit tests execute (task T1 acceptance).
 */
class CorePlaceholderTest {
    @Test
    fun corePlaceholder_holdsGivenValue() {
        val placeholder = CorePlaceholder(value = "core")

        assertThat(placeholder.value).isEqualTo("core")
    }
}
