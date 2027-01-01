package com.sportspilot.app

/** JNI boundary to deterministic Rust quantitative engines. */
object RustEngine {
    init { System.loadLibrary("sportspilot_core") }
    external fun evaluate(requestJson: String): String
    external fun evaluateInPlay(requestJson: String): String
    /** Descriptive Mega Fire statistics; never a future-spin predictor. */
    external fun analyzeRoulette(spinsJson: String): String
    /** Reproducible synthetic null simulation; not a betting forecast. */
    external fun simulateRoulette(configJson: String): String
}
