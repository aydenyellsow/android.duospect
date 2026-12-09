package com.example.domain

import java.util.concurrent.atomic.AtomicInteger

data class RenderedCardPlacement(
    val id: String,
    val columnIndex: Int,
    val columnCount: Int,
    val leftFraction: Float,
    val rightFraction: Float
)

data class RenderedViewportSample(
    val topTimeMs: Long,
    val dpPerSecond: Double,
    val isGestureActive: Boolean,
    val visibleCardCount: Int = 0,
    val cards: List<RenderedCardPlacement> = emptyList()
)

object TimelineTraceCounters {
    @Volatile
    var enabled: Boolean = false

    val dailySummaryComputations = AtomicInteger(0)
    val spaceBlockBuilds = AtomicInteger(0)
    val layoutCacheMisses = AtomicInteger(0)
    val textMeasurements = AtomicInteger(0)
    val renderedSamples = mutableListOf<RenderedViewportSample>()

    fun reset() {
        dailySummaryComputations.set(0)
        spaceBlockBuilds.set(0)
        layoutCacheMisses.set(0)
        textMeasurements.set(0)
        synchronized(renderedSamples) {
            renderedSamples.clear()
        }
    }

    fun onDailySummaryCompute() {
        if (enabled) dailySummaryComputations.incrementAndGet()
    }

    fun onSpaceBlockBuild() {
        if (enabled) spaceBlockBuilds.incrementAndGet()
    }

    fun onLayoutCacheMiss() {
        if (enabled) layoutCacheMisses.incrementAndGet()
    }

    fun onTextMeasurement() {
        if (enabled) textMeasurements.incrementAndGet()
    }

    fun onRenderFrame(
        topTimeMs: Long,
        dpPerSecond: Double,
        isGestureActive: Boolean,
        cards: List<RenderedCardPlacement> = emptyList()
    ) {
        if (!enabled) return
        synchronized(renderedSamples) {
            renderedSamples.add(
                RenderedViewportSample(
                    topTimeMs = topTimeMs,
                    dpPerSecond = dpPerSecond,
                    isGestureActive = isGestureActive,
                    visibleCardCount = cards.size,
                    cards = cards
                )
            )
        }
    }

    fun snapshotSamples(): List<RenderedViewportSample> = synchronized(renderedSamples) {
        renderedSamples.toList()
    }
}
