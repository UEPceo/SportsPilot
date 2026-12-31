package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorTraceFingerprintTest {
    @Test fun fingerprintIsDeterministicAndSha256Sized() {
        val first = ErrorTraceRepository.digest("paper|evaluate|native_error")
        val second = ErrorTraceRepository.digest("paper|evaluate|native_error")
        assertEquals(first, second)
        assertEquals(64, first.length)
    }
}
