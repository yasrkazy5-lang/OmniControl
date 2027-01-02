package com.omnicontrol.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PerformanceDoctorTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `computes real percentiles and success rate`() {
        val monitor = PerformanceMonitor()
        listOf(100L, 200L, 300L, 400L, 1000L).forEach { monitor.record("tap", it, true) }
        monitor.record("tap", 50L, false)

        val stats = monitor.stats().single()
        assertEquals(6, stats.count)
        assertEquals(5, stats.successes)
        assertEquals(1, stats.failures)
        assertEquals(1000L, stats.maxMs)
        // Nearest-rank: the 3rd of 6 sorted values (50,100,200,300,400,1000).
        assertEquals(200L, stats.p50Ms)
        assertEquals(1000L, stats.p95Ms)
        assertTrue(stats.successRate > 0.83)
    }

    @Test
    fun `detects slow operations over the threshold`() {
        val monitor = PerformanceMonitor()
        repeat(3) { monitor.record("screen_snapshot", 1300, true) }
        repeat(3) { monitor.record("device_status", 20, true) }

        val slow = monitor.slowOperations(thresholdMs = 1000)
        assertEquals(listOf("screen_snapshot"), slow.map { it.operation })
        assertTrue(monitor.recommendations().any { it.title.contains("screen_snapshot") })
    }

    @Test
    fun `detects recurring failures`() {
        val monitor = PerformanceMonitor()
        repeat(3) { monitor.record("tap", 90, false) }
        monitor.record("tap", 90, true)
        val failures = monitor.recurringFailures(minFailures = 3)
        assertEquals(1, failures.size)
        assertEquals(3, failures[0].failures)
    }

    @Test
    fun `no measurements means no invented numbers`() {
        val monitor = PerformanceMonitor()
        assertTrue(monitor.stats().isEmpty())
        val recommendations = monitor.recommendations()
        assertEquals(1, recommendations.size)
        assertEquals("info", recommendations[0].severity)
        assertTrue(recommendations[0].title.contains("No measurements"))
    }

    @Test
    fun `capacity is bounded`() {
        val monitor = PerformanceMonitor(capacity = 5)
        repeat(20) { monitor.record("tap", it.toLong(), true) }
        assertEquals(5, monitor.size())
    }

    @Test
    fun `history persists across restarts`() {
        val monitor = PerformanceMonitor()
        monitor.record("tap", 120, true)
        monitor.record("tap", 80, false)
        val history = FilePerformanceHistory(File(folder.root, "perf.json"))
        history.save(monitor.snapshot())

        val restored = PerformanceMonitor()
        val samples = history.load()
        assertEquals(2, samples.size)
        samples.forEach { restored.record(it.operation, it.durationMs, it.success) }
        assertEquals(2, restored.stats().single().count)
    }

    @Test
    fun `clear removes samples`() {
        val monitor = PerformanceMonitor()
        monitor.record("tap", 10, true)
        monitor.clear()
        assertEquals(0, monitor.size())
    }
}
