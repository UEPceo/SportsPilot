package com.sportspilot.app

/**
 * JNI boundary to the authoritative Rust strategy/value/risk implementation.
 * The caller must only pass predictions backed by an eligible model registry entry.
 */
object RustEngine {
    init {
        System.loadLibrary("sportspilot_core")
    }

    external fun evaluate(requestJson: String): String

    /** In-play position recommendation; no bet/cash-out execution is performed. */
    external fun evaluateInPlay(requestJson: String): String
}
