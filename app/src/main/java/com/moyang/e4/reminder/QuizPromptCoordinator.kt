package com.moyang.e4.reminder

import java.util.concurrent.atomic.AtomicBoolean

/** Serializes overlay ownership so only one quiz can be visible at a time. */
class QuizPromptCoordinator {
    private val overlayActive = AtomicBoolean(false)

    fun hasActiveQuestion(): Boolean = overlayActive.get()

    fun tryAcquireOverlay(): Boolean = overlayActive.compareAndSet(false, true)

    fun releaseOverlay() {
        overlayActive.set(false)
    }
}
